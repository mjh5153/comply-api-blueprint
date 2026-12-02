package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The scheduler's Google OIDC token through the real filter chain, with a test signing key (no network). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(SchedulerAuthIT.SignedSchedulerTokens.class)
@Implements({"SEC-01", "SEC-04", "SCAN-23"})
class SchedulerAuthIT {
    static final String AUDIENCE = "comply-api-scheduler";
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();

    @TestConfiguration(proxyBeanMethods = false)
    static class SignedSchedulerTokens {
        @Bean
        @Primary
        GoogleOidcVerifier testSchedulerTokenVerifier() {
            return GoogleOidcVerifier.withKey(AUDIENCE, Set.of(OidcTestTokens.SCHEDULER_EMAIL), TOKENS.publicKey(),
                    Clock.systemUTC());
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<String> post(String path, String token) {
        return ScanIntake.send(http, HttpMethod.POST, path, token, null, null);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SCAN-23")
    void SEC01_SCAN23_aVerifiedSchedulerTokenRunsTheDerivedStateCheck() {
        DerivedStateCheckIT.publishAndAudit();

        ResponseEntity<String> response = post("/internal/derived-state/check",
                TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL));

        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_theSchedulerTokenIsUnauthorizedOffItsOwnRoutes() {
        String token = TOKENS.token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);
        String tenant = ApiTestDatabase.OPERATOR_TENANT.value().toString();

        ResponseEntity<String> deletion = post("/v1/admin/tenants/" + tenant + "/deletion", token);
        assertThat(deletion.getStatusCode().value()).as(deletion.getBody()).isEqualTo(401);
        ResponseEntity<String> hold = post("/v1/admin/tenants/" + tenant + "/holds", token);
        assertThat(hold.getStatusCode().value()).as(hold.getBody()).isEqualTo(401);
        ResponseEntity<String> wrongMethod = ScanIntake.send(http, HttpMethod.GET, "/internal/derived-state/check",
                token, null, null);
        assertThat(wrongMethod.getStatusCode().value()).as(wrongMethod.getBody()).isEqualTo(401);
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_aTokenForAnotherAudienceIdentityOrKeyIsUnauthorizedOnTheDrain() {
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("wrong audience", TOKENS.token("https://comply-api.example", OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("scan identity", TOKENS.token(AUDIENCE, OidcTestTokens.SCAN_EMAIL));
        refused.put("another key", OidcTestTokens.generate().token(AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL));
        for (Map.Entry<String, String> c : refused.entrySet()) {
            ResponseEntity<String> response = post("/internal/outbox/drain", c.getValue());
            assertThat(response.getStatusCode().value()).as(c.getKey()).isEqualTo(401);
            assertThat(response.getHeaders().getFirst("WWW-Authenticate")).as(c.getKey()).isEqualTo("Bearer");
        }
    }
}
