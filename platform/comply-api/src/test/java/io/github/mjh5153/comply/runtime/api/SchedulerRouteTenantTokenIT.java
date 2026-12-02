package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.testing.IdpTestTokens;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A real Identity Platform tenant token on the three scheduler routes (spec 4.2), with test signing keys. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import({TenantSignInIT.SignedTenantTokens.class, SchedulerAuthIT.SignedSchedulerTokens.class})
@Implements({"SEC-01", "SEC-04", "DEC-IDP"})
class SchedulerRouteTenantTokenIT {
    static final Map<String, String> ROUTES = new LinkedHashMap<>();

    static {
        ROUTES.put("/internal/outbox/drain", "OUTBOX_RELAY");
        ROUTES.put("/internal/disposition/run", "DATA_DISPOSER");
        ROUTES.put("/internal/derived-state/check", "DERIVED_STATE_CHECK");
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
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC01_SEC04_DECIDP_aMappedTenantTokenIsRefusedOnEverySchedulerRouteEvenWithTheRole() {
        String idp = TenantSignInIT.idpTenant();
        TenantSignInIT.mapped(idp);
        for (Map.Entry<String, String> route : ROUTES.entrySet()) {
            String plain = TenantSignInIT.TOKENS.sign(
                    IdpTestTokens.claims(TenantSignInIT.PROJECT, idp, "user-" + idp));
            String withRole = TenantSignInIT.TOKENS.sign(
                    IdpTestTokens.claims(TenantSignInIT.PROJECT, idp, "user-" + idp, route.getValue()));
            for (String token : List.of(plain, withRole)) {
                ResponseEntity<String> response = post(route.getKey(), token);
                assertThat(response.getStatusCode().value()).as(route.getKey()).isEqualTo(403);
                assertThat(response.getBody()).as(route.getKey()).contains("NOT_OPERATOR");
            }
        }
    }

    @Test
    @Tag("SEC-01")
    @Tag("SEC-04")
    void SEC01_SEC04_theSchedulerTokenIsStillAcceptedBesideTheTenantAuthenticator() {
        DerivedStateCheckIT.publishAndAudit();
        String scheduler = SchedulerAuthIT.TOKENS.token(SchedulerAuthIT.AUDIENCE, OidcTestTokens.SCHEDULER_EMAIL);

        ResponseEntity<String> check = post("/internal/derived-state/check", scheduler);
        assertThat(check.getStatusCode().value()).as(check.getBody()).isEqualTo(200);
        for (String path : List.of("/internal/outbox/drain", "/internal/disposition/run")) {
            // Authenticated and authorized; the body depends on the relay and disposer pools (their own ITs).
            assertThat(post(path, scheduler).getStatusCode().value()).as(path).isNotIn(401, 403);
        }
    }
}
