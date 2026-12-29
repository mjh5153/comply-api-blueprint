package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.web.AdminProblems;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"TEST-17", "RGW-API-03", "RKG-13"})
class AdminCatalogContractIT {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String SPEC = "/openapi/admin-catalog.yaml";
    static final ReviewSeeds SEEDS = new ReviewSeeds(ApiTestDatabase.DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static JsonNode document() throws IOException {
        try (InputStream in = AdminCatalogContractIT.class.getResourceAsStream(SPEC)) {
            return JSON.valueToTree(new Yaml().load(in));
        }
    }

    /** A 2020-12 schema for one component, with every #/components/... ref resolvable against the whole document. */
    static JsonSchema schema(JsonNode document, String component) {
        ObjectNode root = document.deepCopy();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        root.put("$ref", "#/components/schemas/" + component);
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root);
    }

    ResponseEntity<String> post(UUID draft, String action, String token, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + draft + "/" + action, HttpMethod.POST,
                new HttpEntity<>(json, headers), String.class);
    }

    static void assertMatches(JsonNode document, ResponseEntity<String> response) throws IOException {
        int status = response.getStatusCode().value();
        JsonNode documented = document.at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1validate/post/responses/" + status);
        assertThat(documented.isMissingNode()).as("status %s is documented", status).isFalse();
        String component = status == 200 ? "ReviewResponse" : "Problem";
        String mediaType = status == 200 ? "application/json" : "application/problem+json";
        assertThat(response.getHeaders().getContentType().toString()).startsWith(mediaType);
        Set<ValidationMessage> errors = schema(document, component).validate(JSON.readTree(response.getBody()));
        assertThat(errors).as("%s %s", status, response.getBody()).isEmpty();
    }

    @Test
    @Tag("TEST-17")
    void TEST17_everyAdminResponseMatchesTheOpenApiDocument() throws IOException {
        JsonNode document = document();
        String reviewer = TestTenantAuthenticator.tokenFor(OPERATOR, "contract-reviewer", "CATALOG_REVIEWER");
        String publisher = TestTenantAuthenticator.tokenFor(OPERATOR, "contract-publisher", "CATALOG_PUBLISHER");
        UUID good = SEEDS.nistDraft().draftId();
        UUID bad = SEEDS.nistDraftWithInvalidUnit().draftId();

        List<ResponseEntity<String>> responses = List.of(
                post(good, "validate", reviewer, null),
                post(good, "approve", reviewer, null),
                post(good, "publish", publisher, null),
                post(bad, "validate", reviewer, null),
                post(bad, "reject", reviewer, "{\"reason\": \"SOURCE_DEFECT\"}"),
                post(bad, "approve", reviewer, null),
                post(UUID.randomUUID(), "validate", reviewer, null),
                post(good, "reject", reviewer, "{\"reason\": \"nope\"}"),
                post(good, "publish", reviewer, null),
                post(good, "validate", "test:not-a-token", null));
        assertThat(responses).extracting(r -> r.getStatusCode().value())
                .containsExactly(200, 200, 200, 200, 200, 409, 404, 400, 403, 401);
        for (ResponseEntity<String> response : responses) {
            assertMatches(document, response);
        }
        assertThat(document.at("/paths").size()).isEqualTo(15);
        for (String action : List.of("validate", "approve", "reject", "publish")) {
            assertThat(document.at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1" + action + "/post").isMissingNode())
                    .as(action).isFalse();
        }
    }

    @Test
    @Tag("TEST-17")
    void TEST17_everyErrorCodeHasADocumentedProblemResponse() throws IOException {
        JsonNode document = document();
        JsonNode codes = document.at("/components/schemas/Problem/properties/code/enum");
        Set<String> documented = new TreeSet<>();
        codes.forEach(c -> documented.add(c.asText()));
        Set<String> expected = new TreeSet<>(Set.of("INVALID_REQUEST"));
        for (ReviewErrorCode code : ReviewErrorCode.values()) {
            expected.add(code.name());
            String status = String.valueOf(AdminProblems.of(code).getStatusCode().value());
            // Carry codes come only from POST carry-decisions; every other code can come from publish.
            String operation = code.name().startsWith("CARRY_") ? "carry-decisions" : "publish";
            assertThat(document.at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1" + operation + "/post/responses/"
                    + status).isMissingNode()).as(code.name()).isFalse();
            assertThat(schema(document, "Problem").validate(JSON.valueToTree(AdminProblems.of(code).getBody())))
                    .as(code.name()).isEmpty();
        }
        assertThat(documented).isEqualTo(expected);
    }

    @Test
    @Tag("RKG-13")
    void RKG13_everyFindingCodeIsInTheDocumentedFindingsEnum() throws IOException {
        JsonNode items = document().at("/components/schemas/ReviewResponse/properties/findings/items/enum");
        List<String> documented = new ArrayList<>();
        items.forEach(c -> documented.add(c.asText()));
        List<String> expected = Arrays.stream(FindingCode.values()).map(Enum::name).toList();
        assertThat(documented).isEqualTo(expected);
    }

    @Test
    @Tag("RGW-API-03")
    void RGWAPI03_summaryOnlyParametersSayTheyApplyOnlyWithViewSummary() throws IOException {
        JsonNode parameters = document().at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1ai-proposals/get/parameters");

        assertThat(parameters.size()).isEqualTo(5);
        assertThat(parameters.get(1).path("name").asText()).isEqualTo("view");
        assertThat(parameters.get(1).path("description").asText())
                .contains("Without view", "status, cursor and limit are ignored");
        for (int i = 2; i < 5; i++) {
            assertThat(parameters.get(i).path("description").asText()).as("parameter %d", i)
                    .startsWith("Only with view=summary.");
        }
        assertThat(parameters.get(2).path("name").asText()).isEqualTo("status");
        assertThat(parameters.get(3).path("$ref").asText()).isEqualTo("#/components/parameters/cursor");
        assertThat(parameters.get(4).path("$ref").asText()).isEqualTo("#/components/parameters/limit");
    }
}
