package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The flag defaults to false. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"NG-05"})
class AdminAiProposalDisabledIT {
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

    ResponseEntity<String> exchange(HttpMethod method, String path, String token, String json) {
        return AiTestConfiguration.exchange(http, method, path, token, json);
    }

    @Test
    @Tag("NG-05")
    void NG05_flagOffGives404FeatureDisabledOnEveryAiEndpoint() {
        UUID draft = SEEDS.nistDraft().draftId();
        List<ResponseEntity<String>> responses = List.of(
                exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null),
                exchange(HttpMethod.GET, draft + "/ai-proposals", REVIEWER, null),
                exchange(HttpMethod.POST, draft + "/ai-proposals/" + UUID.randomUUID() + "/accept", REVIEWER, null),
                exchange(HttpMethod.POST, draft + "/ai-proposals/" + UUID.randomUUID() + "/reject", REVIEWER,
                        "{\"reason\": \"OTHER\"}"),
                // checked before the role
                exchange(HttpMethod.POST, draft + "/ai-proposals", PUBLISHER, null),
                // and before the body is read, so a malformed or missing reject body still gets 404 (NG-05)
                exchange(HttpMethod.POST, draft + "/ai-proposals/" + UUID.randomUUID() + "/reject", REVIEWER,
                        "{\"reason\":\"nope\"}"),
                exchange(HttpMethod.POST, draft + "/ai-proposals/" + UUID.randomUUID() + "/reject", REVIEWER, null));
        for (ResponseEntity<String> response : responses) {
            AiTestConfiguration.assertProblem(response, 404, "FEATURE_DISABLED");
        }
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_PARSED");
    }
}
