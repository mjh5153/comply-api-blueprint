package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "comply.web.origins=https://workbench.example.test")
@ActiveProfiles("test")
@Implements({"RGW-API-08"})
class WebOriginsApiIT {
    static final String ALLOWED = "https://workbench.example.test";
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "reviewer-1",
            "CATALOG_REVIEWER");
    static final HttpClient CLIENT = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @LocalServerPort
    int port;

    HttpResponse<String> send(String method, String path, String... headers) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody());
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_theConfiguredOriginGetsPreflightAndResponseHeadersWithoutCredentials() throws Exception {
        HttpResponse<String> preflight = send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", ALLOWED,
                "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "authorization,content-type");
        assertThat(preflight.statusCode()).as("a preflight never reaches authentication").isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Headers").orElseThrow().toLowerCase(Locale.ROOT))
                .contains("authorization").contains("content-type");
        assertThat(preflight.headers().firstValue("Access-Control-Max-Age")).contains("600");
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();

        HttpResponse<String> actual = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", ALLOWED,
                "Authorization", "Bearer " + REVIEWER);
        assertThat(actual.statusCode()).isEqualTo(200);
        assertThat(actual.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED);
        assertThat(actual.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_otherOriginsMethodsAndHeadersAreRefused() throws Exception {
        HttpResponse<String> evil = send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", "https://evil.example.test",
                "Access-Control-Request-Method", "GET");
        assertThat(evil.statusCode()).isEqualTo(403);
        assertThat(evil.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();

        HttpResponse<String> evilGet = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin",
                "https://evil.example.test", "Authorization", "Bearer " + REVIEWER);
        assertThat(evilGet.statusCode()).isEqualTo(403);
        assertThat(evilGet.body()).isEqualTo("Invalid CORS request");

        assertThat(send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", ALLOWED,
                "Access-Control-Request-Method", "DELETE").statusCode()).isEqualTo(403);
        assertThat(send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", ALLOWED,
                "Access-Control-Request-Method", "GET", "Access-Control-Request-Headers", "x-other").statusCode())
                .isEqualTo(403);
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_requestsWithoutAnOriginAreUnaffected() throws Exception {
        HttpResponse<String> plain = send("GET", "/v1/admin/catalog-drafts?limit=1", "Authorization",
                "Bearer " + REVIEWER);
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
        assertThat(send("GET", "/v1/admin/catalog-drafts?limit=1").statusCode()).isEqualTo(401);
    }

    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_anAllowedOriginsUnauthorizedResponseKeepsTheAllowOriginHeader() throws Exception {
        HttpResponse<String> noToken = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", ALLOWED);
        HttpResponse<String> badToken = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", ALLOWED,
                "Authorization", "Bearer test:not-a-token");

        for (HttpResponse<String> unauthorized : List.of(noToken, badToken)) {
            assertThat(unauthorized.statusCode()).isEqualTo(401);
            assertThat(unauthorized.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("application/problem+json"));
            // The browser can read the 401 only if the CORS header survives authentication.
            assertThat(unauthorized.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED);
            assertThat(unauthorized.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
        }
    }
}
