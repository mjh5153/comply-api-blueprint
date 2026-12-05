package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"RGW-API-08"})
class WebOriginsDefaultIT {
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
    void RGWAPI08_withNoConfiguredOriginEveryCrossOriginRequestIsRefused() throws Exception {
        for (String origin : List.of("https://workbench.example.test", "http://localhost:4200")) {
            assertThat(send("OPTIONS", "/v1/admin/catalog-drafts", "Origin", origin,
                    "Access-Control-Request-Method", "GET").statusCode()).as(origin).isEqualTo(403);
            assertThat(send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", origin,
                    "Authorization", "Bearer " + REVIEWER).statusCode()).as(origin).isEqualTo(403);
        }
        HttpResponse<String> plain = send("GET", "/v1/admin/catalog-drafts?limit=1", "Authorization",
                "Bearer " + REVIEWER);
        assertThat(plain.statusCode()).isEqualTo(200);
        assertThat(plain.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }
}
