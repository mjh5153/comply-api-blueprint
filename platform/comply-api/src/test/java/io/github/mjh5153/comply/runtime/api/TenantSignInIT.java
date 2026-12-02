package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.api.client.json.webtoken.JsonWebToken;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdentityPlatformVerifier;
import io.github.mjh5153.comply.adapters.identity.testing.IdpTestTokens;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.adapters.jdbc.JdbcIdpTenantDirectory;
import io.github.mjh5153.comply.runtime.api.security.IdentityPlatformTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** An Identity Platform ID token through the real filter chain, with a test signing key (no network). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TenantSignInIT.SignedTenantTokens.class)
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
class TenantSignInIT {
    static final String PROJECT = IdpTestTokens.PROJECT;
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();

    /** Replaces the test-profile authenticator with the production one, keyed to the test signing key. */
    @TestConfiguration(proxyBeanMethods = false)
    static class SignedTenantTokens {
        @Bean
        @Primary
        TenantAuthenticator identityPlatformTenantAuthenticator(DataSource dataSource) {
            return new IdentityPlatformTenantAuthenticator(
                    IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(), Clock.systemUTC()),
                    new JdbcIdpTenantDirectory(dataSource));
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static String idpTenant() {
        return "tenant-" + UUID.randomUUID().toString().substring(0, 8);
    }

    static TenantId mapped(String idpTenant) {
        TenantId tenant = new TenantId(UUID.randomUUID());
        ApiTestDatabase.DB.seedTenant(tenant, "ACTIVE");
        ApiTestDatabase.DB.admin()
                .sql("insert into comply.idp_tenant (idp_tenant_id, comply_tenant_id) values (:i, :t)")
                .param("i", idpTenant).param("t", tenant.value()).update();
        return tenant;
    }

    static String token(String idpTenant) {
        return TOKENS.sign(IdpTestTokens.claims(PROJECT, idpTenant, "user-" + idpTenant));
    }

    <T> ResponseEntity<T> call(HttpMethod method, String token, String json, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/me", method, new HttpEntity<>(json, headers), type);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    @Tag("DEC-IDP")
    void SEC01_INV07_DECIDP_aMappedTenantTokenSeesOnlyItsOwnTenant() {
        String idpA = idpTenant();
        String idpB = idpTenant();
        TenantId a = mapped(idpA);
        TenantId b = mapped(idpB);

        ResponseEntity<Map> asA = call(HttpMethod.GET, token(idpA), null, Map.class);
        ResponseEntity<Map> asB = call(HttpMethod.GET, token(idpB), null, Map.class);

        assertThat(asA.getStatusCode().value()).isEqualTo(200);
        assertThat(asA.getBody()).containsEntry("tenantId", a.value().toString())
                .containsEntry("tenantStatus", "ACTIVE");
        assertThat(asA.getBody().toString()).doesNotContain(b.value().toString());
        assertThat(asB.getStatusCode().value()).isEqualTo(200);
        assertThat(asB.getBody()).containsEntry("tenantId", b.value().toString());
        assertThat(asB.getBody().toString()).doesNotContain(a.value().toString());
    }

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anUnmappedOrUnverifiableTenantTokenIsUnauthorized() {
        String idp = idpTenant();
        mapped(idp);
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("unmapped tenant", token(idpTenant()));
        refused.put("another project", TOKENS.sign(IdpTestTokens.claims("other-project", idp, "user-1")));
        refused.put("another key", OidcTestTokens.generate().sign(IdpTestTokens.claims(PROJECT, idp, "user-1")));
        refused.put("expired", TOKENS.sign(IdpTestTokens.claims(PROJECT, idp, "user-1")
                .setExpirationTimeSeconds(Instant.now().getEpochSecond() - 1)));
        refused.put("scheduler token", TOKENS.token("comply-api-scheduler", OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("test authenticator format", "test:" + UUID.randomUUID() + ":user-1");
        for (Map.Entry<String, String> c : refused.entrySet()) {
            ResponseEntity<String> response = call(HttpMethod.GET, c.getValue(), null, String.class);
            assertThat(response.getStatusCode().value()).as(c.getKey()).isEqualTo(401);
            assertThat(response.getHeaders().getFirst("WWW-Authenticate")).as(c.getKey()).isEqualTo("Bearer");
        }
        assertThat(call(HttpMethod.GET, null, null, String.class).getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_aBodyTenantIdIsStillRejectedWith400() {
        String idp = idpTenant();
        mapped(idp);

        ResponseEntity<String> response = call(HttpMethod.POST, token(idp),
                "{\"tenantId\":\"" + UUID.randomUUID() + "\"}", String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody()).contains("tenant-in-body");
    }

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anAnonymousTokenForAMappedTenantIsUnauthorized() {
        String idp = idpTenant();
        mapped(idp);
        JsonWebToken.Payload anonymous = IdpTestTokens.claims(PROJECT, idp, "anon-" + idp);
        anonymous.set("firebase", Map.of("tenant", idp, "sign_in_provider", "anonymous"));

        ResponseEntity<String> refused = call(HttpMethod.GET, TOKENS.sign(anonymous), null, String.class);
        assertThat(refused.getStatusCode().value()).isEqualTo(401);
        assertThat(refused.getHeaders().getFirst("WWW-Authenticate")).isEqualTo("Bearer");
        // The same tenant with a password sign-in still works.
        assertThat(call(HttpMethod.GET, token(idp), null, String.class).getStatusCode().value()).isEqualTo(200);
    }
}
