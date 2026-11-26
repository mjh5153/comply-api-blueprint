package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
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
@Implements({"AGT-29"})
class AdminCatalogUnconfiguredPublisherIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
        registry.add("COMPLY_PUBLISHER_DB_URL", () -> "");
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @Tag("AGT-29")
    void AGT29_anUnconfiguredPublisherPoolFailsClosedWith503() {
        ReviewSeeds seeds = new ReviewSeeds(ApiTestDatabase.DB);
        UUID draft = seeds.nistDraft().draftId();
        seeds.approve(draft, "reviewer-1");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "publisher-1", "CATALOG_PUBLISHER"));

        ResponseEntity<JsonNode> response = http.exchange("/v1/admin/catalog-drafts/" + draft + "/publish",
                HttpMethod.POST, new HttpEntity<>(null, headers), JsonNode.class);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getBody().path("code").asText()).isEqualTo("UNAVAILABLE");
        assertThat(seeds.state(draft)).isEqualTo("HUMAN_APPROVED");
    }
}
