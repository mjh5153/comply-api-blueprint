package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"FR-07", "FR-13", "SCAN-07", "SCAN-23", "AC-06", "INV-03"})
class AdminCatalogApiIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-1", "CATALOG_PUBLISHER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<JsonNode> post(UUID draft, String action, String token, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + draft + "/" + action, HttpMethod.POST,
                new HttpEntity<>(json, headers), JsonNode.class);
    }

    static void assertProblem(ResponseEntity<JsonNode> response, int status, String code) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(response.getBody().path("code").asText()).isEqualTo(code);
        assertThat(response.getBody().path("type").asText())
                .isEqualTo("urn:comply:problem:" + code.toLowerCase(Locale.ROOT).replace('_', '-'));
    }

    @Test
    @Tag("FR-07")
    @Tag("FR-13")
    @Tag("SCAN-07")
    void FR07_FR13_SCAN07_reviewerAndPublisherTakeADraftToPublished() {
        UUID draft = SEEDS.nistDraft().draftId();

        ResponseEntity<JsonNode> validated = post(draft, "validate", REVIEWER, null);
        assertThat(validated.getStatusCode().value()).isEqualTo(200);
        assertThat(validated.getBody().path("state").asText()).isEqualTo("VALIDATED");
        assertThat(validated.getBody().path("outcome").asText()).isEqualTo("SUCCEEDED");
        assertThat(post(draft, "approve", REVIEWER, null).getBody().path("state").asText()).isEqualTo("HUMAN_APPROVED");

        ResponseEntity<JsonNode> published = post(draft, "publish", PUBLISHER, null);
        assertThat(published.getStatusCode().value()).isEqualTo(200);
        assertThat(published.getBody().path("state").asText()).isEqualTo("PUBLISHED");
        assertThat(published.getBody().path("acknowledgment").asText()).isEqualTo("PUBLISHED_COMMITTED");
        assertThat(published.getBody().path("catalogVersionId").asText()).matches("catalog_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*");
        assertThat(published.getBody().path("rulesetVersionId").asText())
                .isEqualTo(published.getBody().path("catalogVersionId").asText().replace("catalog_", "ruleset_"));

        UUID rejected = SEEDS.nistDraftWithInvalidUnit().draftId();
        ResponseEntity<JsonNode> failed = post(rejected, "validate", REVIEWER, null);
        assertThat(failed.getBody().path("outcome").asText()).isEqualTo("FAILED");
        assertThat(failed.getBody().path("findings").toString()).contains("UNIT_SCHEMA_INVALID");
        assertThat(post(rejected, "reject", REVIEWER, "{\"reason\": \"PARSER_DEFECT\"}").getBody().path("state").asText())
                .isEqualTo("REJECTED");

        assertProblem(post(rejected, "approve", REVIEWER, null), 409, "ILLEGAL_TRANSITION");
        assertProblem(post(UUID.randomUUID(), "validate", REVIEWER, null), 404, "DRAFT_NOT_FOUND");
        assertProblem(post(draft, "reject", REVIEWER, "{\"reason\": \"free text\"}"), 400, "INVALID_REQUEST");
        assertProblem(post(draft, "reject", REVIEWER, "{\"reason\": \"OTHER\", \"note\": \"x\"}"), 400, "INVALID_REQUEST");
        assertProblem(post(draft, "validate", REVIEWER, "{\"x\": 1}"), 400, "INVALID_REQUEST");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(REVIEWER);
        assertProblem(http.exchange("/v1/admin/catalog-drafts/not-a-uuid/validate", HttpMethod.POST,
                new HttpEntity<>(null, headers), JsonNode.class), 400, "INVALID_REQUEST");
        assertProblem(post(draft, "publish", REVIEWER, null), 403, "MISSING_ROLE");

        TenantId customer = new TenantId(UUID.randomUUID());
        DB.seedTenant(customer, "ACTIVE");
        assertProblem(post(draft, "validate", TestTenantAuthenticator.tokenFor(customer, "x", "CATALOG_REVIEWER"), null),
                403, "NOT_OPERATOR");
    }

    @Test
    @Tag("SCAN-23")
    void SCAN23_separationOfDutiesHoldsEvenForAPrincipalWithBothRoles() {
        String both = TestTenantAuthenticator.tokenFor(OPERATOR, "both-1", "CATALOG_REVIEWER", "CATALOG_PUBLISHER");
        UUID draft = SEEDS.nistDraft().draftId();
        post(draft, "validate", both, null);
        post(draft, "approve", both, null);

        assertProblem(post(draft, "publish", both, null), 403, "SEPARATION_OF_DUTIES");
        assertThat(SEEDS.state(draft)).isEqualTo("HUMAN_APPROVED");
        assertThat(post(draft, "publish", PUBLISHER, null).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @Tag("AC-06")
    @Tag("INV-03")
    void AC06_INV03_twoConcurrentPublishesGiveOne200AndOne409() throws Exception {
        UUID draft = SEEDS.nistDraft().draftId();
        SEEDS.approve(draft, "reviewer-1");
        String second = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-2", "CATALOG_PUBLISHER");
        long publishedBefore = SEEDS.count("catalog_version");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<ResponseEntity<JsonNode>>> calls = new ArrayList<>();
            for (String token : List.of(PUBLISHER, second)) {
                calls.add(pool.submit(() -> {
                    go.await();
                    return post(draft, "publish", token, null);
                }));
            }
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<ResponseEntity<JsonNode>> call : calls) {
                ResponseEntity<JsonNode> response = call.get(30, TimeUnit.SECONDS);
                statuses.add(response.getStatusCode().value());
                if (response.getStatusCode().value() == 409) {
                    assertThat(response.getBody().path("code").asText()).isIn("PUBLICATION_CONFLICT", "ILLEGAL_TRANSITION");
                }
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(SEEDS.count("catalog_version")).isEqualTo(publishedBefore + 1);
    }
}
