package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ApiTestDatabase.DB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.runtime.api.security.DenyAllTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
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
class ApiSecurityIT {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @LocalServerPort
    int port;

    static HttpEntity<String> request(String token, String json) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(json, headers);
    }

    static TenantId tenant(String status) {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, status);
        return id;
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_meReturnsOnlyTheAuthenticatedTenant() {
        TenantId a = tenant("ACTIVE");
        tenant("ACTIVE");

        ResponseEntity<Map> response = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(a, "sub-ref-a"), null), Map.class);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("tenantId", a.value().toString())
                .containsEntry("tenantStatus", "ACTIVE");
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_anyBodyTenantIdIsRejectedWith400Problem() {
        TenantId a = tenant("ACTIVE");
        String token = TestTenantAuthenticator.tokenFor(a, "sub-ref-a");

        ResponseEntity<String> flat = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"tenantId\":\"" + UUID.randomUUID() + "\"}"), String.class);
        ResponseEntity<String> nested = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"scope\":{\"items\":[{\"tenant_id\":\"x\"}]}}"), String.class);

        assertThat(flat.getStatusCode().value()).isEqualTo(400);
        assertThat(flat.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(flat.getBody()).contains("tenant-in-body");
        assertThat(nested.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_caseVariantArrayNonJsonContentTypeAndMalformedBodiesAreRejected400() {
        String token = TestTenantAuthenticator.tokenFor(tenant("ACTIVE"), "sub-ref-a");
        String other = UUID.randomUUID().toString();

        ResponseEntity<String> caseVariant = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"TenantID\":\"" + other + "\"}"), String.class);
        ResponseEntity<String> hyphenated = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"tenant-id\":\"" + other + "\"}"), String.class);
        ResponseEntity<String> inArray = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "[{\"ok\":1},{\"Tenant_Id\":\"" + other + "\"}]"), String.class);
        HttpHeaders plain = new HttpHeaders();
        plain.setBearerAuth(token);
        plain.setContentType(MediaType.TEXT_PLAIN);
        ResponseEntity<String> nonJsonContentType = http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>("{\"tenantId\":\"" + other + "\"}", plain), String.class);
        ResponseEntity<String> malformed = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"tenantId\": "), String.class);
        ResponseEntity<String> trailing = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"a\":1}{\"tenantId\":\"" + other + "\"}"), String.class);

        assertThat(caseVariant.getStatusCode().value()).isEqualTo(400);
        assertThat(caseVariant.getBody()).contains("tenant-in-body");
        assertThat(hyphenated.getStatusCode().value()).isEqualTo(400);
        assertThat(inArray.getStatusCode().value()).isEqualTo(400);
        assertThat(inArray.getBody()).contains("tenant-in-body");
        assertThat(nonJsonContentType.getStatusCode().value()).isEqualTo(400);
        assertThat(nonJsonContentType.getBody()).contains("tenant-in-body");
        assertThat(malformed.getStatusCode().value()).isEqualTo(400);
        assertThat(malformed.getBody()).contains("malformed-json");
        assertThat(trailing.getStatusCode().value()).isEqualTo(400);
        assertThat(trailing.getBody()).contains("malformed-json");
        assertUndecodableUtf32BodiesAreRejected400NotSwallowedOr500(token);
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_aDuplicateKeyBodyCannotHideATenantKeyAndIsRejected400() {
        String token = TestTenantAuthenticator.tokenFor(tenant("ACTIVE"), "sub-ref-a");

        ResponseEntity<String> duplicate = http.exchange("/v1/me", HttpMethod.POST,
                request(token, "{\"a\":{\"tenantId\":\"x\"},\"a\":1}"), String.class);

        assertThat(duplicate.getStatusCode().value()).isEqualTo(400);
        assertThat(duplicate.getBody()).contains("malformed-json");
    }

    // Helper, not a test: the register has no ID for "malformed input is 400, not 500", and the traceability rules
    // reject untagged tests. It runs from the SEC-01/INV-07 malformed-body test because an undecodable body must
    // fail closed (400) instead of passing the tenant-key scan unparsed or surfacing as a 500.
    private void assertUndecodableUtf32BodiesAreRejected400NotSwallowedOr500(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        // Jackson auto-detects UTF-32BE from the leading 00 00 00 7B; the second code point is above U+10FFFF.
        byte[] invalidCodePoint = {0, 0, 0, 0x7B, 0, 0, 0, 0x22, 0x7F, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
                0, 0, 0, 0x22, 0, 0, 0, 0x7D};
        // "{" then three bytes of a four-byte character: EOF in the middle of a UTF-32 character.
        byte[] truncated = {0, 0, 0, 0x7B, 0, 0, 0};

        ResponseEntity<String> invalid = http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>(invalidCodePoint, headers), String.class);
        ResponseEntity<String> cut = http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>(truncated, headers), String.class);

        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        assertThat(invalid.getBody()).contains("malformed-json");
        assertThat(cut.getStatusCode().value()).isEqualTo(400);
        assertThat(cut.getBody()).contains("malformed-json");
    }

    @Test
    @Tag("SEC-08")
    @Tag("INV-07")
    @Tag("TEST-06")
    void SEC08_INV07_TEST06_aTokenForOneTenantNeverReachesAnotherTenantsData() {
        TenantId a = tenant("ACTIVE");
        TenantId b = tenant("SUSPENDED");
        TenantId unprovisionedA = new TenantId(UUID.randomUUID());
        String tokenA = TestTenantAuthenticator.tokenFor(a, "sub-ref-a");

        // Regression guard only, NOT evidence: no endpoint reads the query string today, so no break can make this leg
        // fail. It starts to matter the day a controller reads a query parameter. A names B: the response is still A's.
        ResponseEntity<Map> queryAttack = http.exchange("/v1/me?tenantId=" + b.value() + "&tenant_id=" + b.value(),
                HttpMethod.GET, request(tokenA, null), Map.class);
        // A names B in the body: rejected before routing.
        ResponseEntity<String> bodyAttack = http.exchange("/v1/me", HttpMethod.POST,
                request(tokenA, "{\"tenantId\":\"" + b.value() + "\"}"), String.class);
        // An identity for a tenant with no row must not fall through to another tenant's row, and must not leak it.
        ResponseEntity<String> unprovisioned = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(unprovisionedA, "sub-ref-x"), null), String.class);

        assertThat(queryAttack.getStatusCode().value()).isEqualTo(200);
        assertThat(queryAttack.getBody()).containsEntry("tenantId", a.value().toString())
                .containsEntry("tenantStatus", "ACTIVE");
        assertThat(queryAttack.getBody().toString()).doesNotContain(b.value().toString()).doesNotContain("SUSPENDED");
        assertThat(bodyAttack.getStatusCode().value()).isEqualTo(400);
        assertThat(bodyAttack.getBody()).doesNotContain(b.value().toString());
        assertThat(unprovisioned.getStatusCode().value()).isEqualTo(403);
        assertThat(unprovisioned.getBody()).doesNotContain(b.value().toString()).doesNotContain("ACTIVE");
    }

    @Test
    @Tag("SEC-04")
    void SEC04_missingInvalidOrUnprovisionedIdentityFailsClosed() {
        ResponseEntity<String> none = http.exchange("/v1/me", HttpMethod.GET, request(null, null), String.class);
        ResponseEntity<String> invalid = http.exchange("/v1/me", HttpMethod.GET, request("forged", null), String.class);
        ResponseEntity<String> unknown = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(new TenantId(UUID.randomUUID()), "s"), null), String.class);
        ResponseEntity<String> suspended = http.exchange("/v1/me", HttpMethod.GET,
                request(TestTenantAuthenticator.tokenFor(tenant("SUSPENDED"), "s"), null), String.class);

        assertThat(none.getStatusCode().value()).isEqualTo(401);
        assertThat(invalid.getStatusCode().value()).isEqualTo(401);
        assertThat(unknown.getStatusCode().value()).isEqualTo(403);
        assertThat(suspended.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    @Tag("ARCH-21")
    @Tag("NFR-08")
    void ARCH21_NFR08_oversizedBodiesAreRejectedWith413() {
        TenantId a = tenant("ACTIVE");
        String big = "{\"note\":\"" + "x".repeat(70_000) + "\"}";

        ResponseEntity<String> response = http.exchange("/v1/me", HttpMethod.POST,
                request(TestTenantAuthenticator.tokenFor(a, "s"), big), String.class);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
    }

    @Test
    @Tag("ARCH-21")
    @Tag("NFR-08")
    void ARCH21_NFR08_oversizedChunkedBodiesWithoutContentLengthAreRejectedWith413() throws IOException {
        TenantId a = tenant("ACTIVE");
        byte[] big = ("{\"note\":\"" + "x".repeat(66_000) + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) URI.create("http://localhost:" + port + "/v1/me")
                .toURL().openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setChunkedStreamingMode(1024);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + TestTenantAuthenticator.tokenFor(a, "s"));
            try (OutputStream out = connection.getOutputStream()) {
                out.write(big);
            }

            assertThat(connection.getResponseCode()).isEqualTo(413);
        } finally {
            connection.disconnect();
        }
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aNonTestProfileWiresOnlyTheDenyAllAuthenticatorAndRejectsEveryToken() {
        try (ConfigurableApplicationContext ctx = new SpringApplicationBuilder(ComplyApiApplication.class)
                .profiles("local")
                .properties("server.port=0")
                .properties(ApiTestDatabase.properties())
                .run()) {
            assertThat(ctx.getBeansOfType(TenantAuthenticator.class).values())
                    .hasSize(1).allMatch(DenyAllTenantAuthenticator.class::isInstance);
            int port = ((ServletWebServerApplicationContext) ctx).getWebServer().getPort();
            TenantId a = tenant("ACTIVE");
            ResponseEntity<String> response = new TestRestTemplate().exchange("http://localhost:" + port + "/v1/me",
                    HttpMethod.GET, request(TestTenantAuthenticator.tokenFor(a, "s"), null), String.class);
            assertThat(response.getStatusCode().value()).isEqualTo(401);
        }
    }

    @Test
    @Tag("SEC-01")
    void SEC01_prodProfileRefusesToStartWhenTheTestAuthenticatorIsOnTheClasspath() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(ComplyApiApplication.class)
                .profiles("prod")
                .properties("server.port=0")
                .run().close())
                .hasStackTraceContaining("TestTenantAuthenticator is on the classpath");
    }
}
