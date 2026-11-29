package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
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

/**
 * The retention endpoint with a configured disposer login and policies. No OpenAPI schema validation yet: the lifecycle
 * contract arrives with the next task, so the summary is asserted directly.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "TEST-13"})
class DispositionApiIT {
    static final String RUN = "/internal/disposition/run";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
        Login disposer = ApiTestDatabase.DB.loginAs("data_disposer");
        registry.add("COMPLY_DISPOSER_DB_URL", disposer::url);
        registry.add("COMPLY_DISPOSER_DB_USERNAME", disposer::username);
        registry.add("COMPLY_DISPOSER_DB_PASSWORD", disposer::password);
        registry.add("COMPLY_RETENTION_OPS_ATTEMPT", () -> "P30D");
        registry.add("COMPLY_RETENTION_OUTBOX", () -> "P30D");
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<String> run(String bearer) {
        return ScanIntake.send(http, HttpMethod.POST, RUN, bearer, null, null);
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_onlyTheOperatorWithTheDisposerRoleMayRun() throws Exception {
        ResponseEntity<String> wrongRole = run(TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT,
                "ops", "OUTBOX_RELAY"));
        assertThat(wrongRole.getStatusCode().value()).as(wrongRole.getBody()).isEqualTo(403);
        assertThat(ContextScopeApiIT.tree(wrongRole).path("code").asText()).isEqualTo("NOT_OPERATOR");
    }

    @Test
    @Tag("DATA-14")
    @Tag("TEST-13")
    void DATA14_TEST13_aConfiguredRunReturnsCountsOnly() throws Exception {
        ResponseEntity<String> response = run(TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT,
                "ops", "DATA_DISPOSER"));

        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        var body = ContextScopeApiIT.tree(response);
        assertThat(body.path("tenantsVisited").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(body.path("tenantsHeld").isInt()).isTrue();
        assertThat(body.path("startedAt").asText()).isNotBlank();
        // POL-TENANT-RESULT has no duration here: it is reported as such, never disposed.
        assertThat(body.path("records").path("POL-TENANT-RESULT").path("NO_DURATION").asInt())
                .isGreaterThanOrEqualTo(1);
        assertThat(body.path("records").path("POL-OUTBOX").has("DISPOSED")).isTrue();
    }
}
