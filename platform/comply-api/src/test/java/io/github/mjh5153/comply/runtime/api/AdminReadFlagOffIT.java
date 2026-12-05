package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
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
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"NG-05", "RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04"})
class AdminReadFlagOffIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    @Test
    @Tag("NG-05")
    @Tag("RGW-API-03")
    @Tag("RGW-API-04")
    void NG05_RGWAPI03_RGWAPI04_proposalReadsAreHiddenWhenTheFlagIsOff() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        TenantId customer = TenantId.of(UUID.randomUUID().toString());
        DB.seedTenant(customer, "ACTIVE");
        String tenantUser = TestTenantAuthenticator.tokenFor(customer, "reviewer-1", "CATALOG_REVIEWER");
        for (String path : List.of(
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=summary",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=bogus",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/" + staged.proposalId())) {
            for (String token : List.of(REVIEWER, tenantUser)) {
                ResponseEntity<String> response = get(path, token);
                assertThat(response.getStatusCode().value()).as(path).isEqualTo(404);
                AiTestConfiguration.assertProblem(response, 404, "FEATURE_DISABLED");
                assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
            }
        }
    }

    @Test
    @Tag("NG-05")
    @Tag("RGW-API-03")
    @Tag("RGW-API-04")
    void NG05_RGWAPI03_RGWAPI04_flagIsCheckedBeforeParameters() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        for (String path : List.of(
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=bogus&limit=0",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/not-a-uuid")) {
            ResponseEntity<String> response = get(path, REVIEWER);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(404);
            AiTestConfiguration.assertProblem(response, 404, "FEATURE_DISABLED");
            assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        }
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-02")
    void RGWAPI01_RGWAPI02_draftReadsDoNotDependOnTheAiFlag() {
        UUID draftId = new ReviewSeeds(DB).nistDraft().draftId();
        assertThat(get("/v1/admin/catalog-drafts?limit=1", REVIEWER).getStatusCode().value()).isEqualTo(200);
        assertThat(get("/v1/admin/catalog-drafts/" + draftId, REVIEWER).getStatusCode().value()).isEqualTo(200);
    }
}
