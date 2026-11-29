package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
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

/** This context sets no disposer database: the endpoint refuses without touching any database. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"DEC-DISPOSER-ROLE"})
class DispositionUnconfiguredApiIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_anUnconfiguredDisposerRefusesTheRun() throws Exception {
        ResponseEntity<String> response = ScanIntake.send(http, HttpMethod.POST, "/internal/disposition/run",
                TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", "DATA_DISPOSER"), null, null);

        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(503);
        assertThat(ContextScopeApiIT.tree(response).path("code").asText()).isEqualTo("DISPOSER_NOT_CONFIGURED");
    }
}
