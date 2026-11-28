package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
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
@Implements({"DOM-02", "FR-08", "DATA-13", "DATA-31", "CTX-06", "CTX-03", "CTX-07"})
class ContextScopeApiIT {
    static final ObjectMapper JSON = new ObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    static final TenantId TENANT_A = TenantId.of("00000000-0000-0000-0000-0000000000a1");
    static final TenantId TENANT_B = TenantId.of("00000000-0000-0000-0000-0000000000b1");
    static final String CONTEXTS = "/v1/operating-contexts";
    static final String SCOPES = "/v1/assessment-scopes";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @BeforeAll
    static void seed() {
        ApiTestDatabase.DB.seedTenant(TENANT_A, "ACTIVE");
        ApiTestDatabase.DB.seedTenant(TENANT_B, "ACTIVE");
        seedRuleset();
    }

    static void seedRuleset() {
        ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}"),
                        predicate("{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}")),
                List.of("nist:ac-1", "nist:ac-2", "nist:ac-3"));
    }

    static String predicate(String root) {
        return "{\"schemaVersion\":\"predicate/1\",\"root\":" + root + "}";
    }

    @Autowired
    TestRestTemplate http;

    @LocalServerPort
    int port;

    static String tokenA() {
        return TestTenantAuthenticator.tokenFor(TENANT_A, "alice");
    }

    static String tokenB() {
        return TestTenantAuthenticator.tokenFor(TENANT_B, "bob");
    }

    static String observed() {
        return Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    static String assertion(String factId, String value, String observedAt) {
        return "{\"factId\":\"" + factId + "\",\"factVersion\":1,\"subject\":\"acme-corp\",\"value\":" + value
                + ",\"source\":\"ORGANIZATION\",\"method\":\"DECLARED\",\"observedAt\":\"" + observedAt
                + "\",\"verification\":\"SELF_ATTESTED\"}";
    }

    /** The assertion object with one more member before its closing brace. */
    static String with(String assertion, String member) {
        return assertion.substring(0, assertion.length() - 1) + "," + member + "}";
    }

    static String context(String observedAt) {
        return "{\"assertions\":[" + assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", observedAt)
                + "," + assertion("hipaa.entity_type", "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", observedAt)
                + "]}";
    }

    ResponseEntity<String> post(String path, String token, String json, String... extraHeaders) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        for (int i = 0; i < extraHeaders.length; i += 2) {
            headers.set(extraHeaders[i], extraHeaders[i + 1]);
        }
        ResponseEntity<String> response = http.exchange(path, HttpMethod.POST, new HttpEntity<>(json, headers),
                String.class);
        if (response.getStatusCode().value() == 201) {
            // Every created version is checked against scan.yaml, wherever a test posts it.
            try {
                assertValid(path.equals(CONTEXTS) ? "ContextResponse" : "ScopeResponse", response);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        return response;
    }

    ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    /** TestRestTemplate's default client cannot send PATCH, so the verb checks use the JDK client. */
    int status(String method, String path, String token) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString("{}")).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    static JsonNode tree(ResponseEntity<String> response) throws IOException {
        return JSON.readTree(response.getBody());
    }

    static JsonSchema schema(String component) throws IOException {
        JsonNode document;
        try (InputStream in = ContextScopeApiIT.class.getResourceAsStream("/openapi/scan.yaml")) {
            document = JSON.valueToTree(new Yaml().load(in));
        }
        ObjectNode root = document.deepCopy();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        root.put("$ref", "#/components/schemas/" + component);
        return JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root);
    }

    static void assertValid(String component, ResponseEntity<String> response) throws IOException {
        assertThat(schema(component).validate(tree(response))).as("%s %s", component, response.getBody()).isEmpty();
    }

    static String id(ResponseEntity<String> created, String member) throws IOException {
        return tree(created).path(member).asText();
    }

    @Test
    @Tag("DOM-02")
    @Tag("FR-08")
    void DOM02_FR08_aTenantSuppliesContextAndSelectsScope() throws IOException {
        String observedAt = observed();
        ResponseEntity<String> created = post(CONTEXTS, tokenA(), context(observedAt));
        assertThat(created.getStatusCode().value()).as(created.getBody()).isEqualTo(201);
        String contextId = id(created, "contextVersionId");
        assertThat(created.getHeaders().getLocation().toString()).isEqualTo(CONTEXTS + "/" + contextId);

        ResponseEntity<String> read = get(CONTEXTS + "/" + contextId, tokenA());
        assertThat(read.getStatusCode().value()).isEqualTo(200);
        JsonNode body = tree(read);
        assertThat(body.path("contentHash").asText()).matches("sha256:[0-9a-f]{64}");
        assertThat(body).isEqualTo(tree(created));
        JsonNode requested = JSON.readTree(context(observedAt)).path("assertions");
        assertThat(body.path("assertions")).hasSize(2);
        for (int i = 0; i < 2; i++) {
            JsonNode sent = requested.get(i);
            JsonNode stored = body.path("assertions").get(i);
            sent.fieldNames().forEachRemaining(name -> assertThat(stored.path(name)).as(name).isEqualTo(sent.path(name)));
            assertThat(stored.path("late").asBoolean()).isFalse();
            assertThat(stored.path("receivedAt").asText()).isNotEmpty();
        }
        assertValid("ContextResponse", created);

        ResponseEntity<String> scope = post(SCOPES, tokenA(), "{\"contextVersionId\":\"" + contextId
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[]}");
        assertThat(scope.getStatusCode().value()).isEqualTo(201);
        String scopeId = id(scope, "scopeVersionId");
        assertThat(scope.getHeaders().getLocation().toString()).isEqualTo(SCOPES + "/" + scopeId);
        ResponseEntity<String> scopeRead = get(SCOPES + "/" + scopeId, tokenA());
        assertThat(scopeRead.getStatusCode().value()).isEqualTo(200);
        assertThat(tree(scopeRead)).isEqualTo(tree(scope));
        assertThat(tree(scopeRead).path("contextVersionId").asText()).isEqualTo(contextId);
        assertThat(tree(scopeRead).path("regulations").path("include")).hasSize(1);
        assertValid("ScopeResponse", scope);
    }

    @Test
    @Tag("DATA-13")
    void DATA13_aChangeIsANewVersionAndThereIsNoPutOrPatch() throws Exception {
        ResponseEntity<String> first = post(CONTEXTS, tokenA(), context(observed()));
        String firstId = id(first, "contextVersionId");
        ResponseEntity<String> scope = post(SCOPES, tokenA(), "{\"contextVersionId\":\"" + firstId
                + "\",\"regulations\":{\"include\":[\"hipaa\"]}}");
        String scopeId = id(scope, "scopeVersionId");

        for (String path : List.of(CONTEXTS + "/" + firstId, SCOPES + "/" + scopeId)) {
            assertThat(status("PUT", path, tokenA())).as("PUT " + path).isEqualTo(405);
            assertThat(status("PATCH", path, tokenA())).as("PATCH " + path).isEqualTo(405);
            assertThat(status("DELETE", path, tokenA())).as("DELETE " + path).isEqualTo(405);
        }

        String changed = "{\"supersedes\":\"" + firstId + "\",\"assertions\":["
                + assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":false}", observed()) + "]}";
        ResponseEntity<String> second = post(CONTEXTS, tokenA(), changed);
        assertThat(second.getStatusCode().value()).isEqualTo(201);
        String secondId = id(second, "contextVersionId");
        assertThat(secondId).isNotEqualTo(firstId);
        assertThat(tree(second).path("supersedes").asText()).isEqualTo(firstId);

        ResponseEntity<String> old = get(CONTEXTS + "/" + firstId, tokenA());
        assertThat(tree(old)).isEqualTo(tree(first));
        assertThat(tree(old).path("assertions")).hasSize(2);

        ResponseEntity<String> supersedingScope = post(SCOPES, tokenA(), "{\"contextVersionId\":\"" + secondId
                + "\",\"supersedes\":\"" + scopeId + "\",\"regulations\":{\"include\":[\"hipaa\",\"nist-800-53r5:ac-\"]}}");
        assertThat(supersedingScope.getStatusCode().value()).isEqualTo(201);
        assertThat(id(supersedingScope, "scopeVersionId")).isNotEqualTo(scopeId);
        assertThat(tree(get(SCOPES + "/" + scopeId, tokenA()))).isEqualTo(tree(scope));
    }

    private void assertRefused(String what, String path, String body, int status, String code) throws IOException {
        ResponseEntity<String> response = post(path, tokenA(), body);
        assertThat(response.getStatusCode().value()).as(what + " " + response.getBody()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType().toString()).as(what).startsWith("application/problem+json");
        assertThat(tree(response).path("code").asText()).as(what).isEqualTo(code);
        assertValid("Problem", response);
    }

    @Test
    @Tag("DATA-31")
    @Tag("CTX-06")
    void DATA31_CTX06_bodiesAreTypedBoundedAndRejectUnknownMembers() throws IOException {
        String ok = assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", observed());
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            many.add(assertion("f" + i, "{\"state\":\"ABSENT\"}", "2026-01-01T00:00:00Z"));
        }
        Map<String, String> invalid = new java.util.LinkedHashMap<>();
        invalid.put("201 assertions", "{\"assertions\":[" + String.join(",", many) + "]}");
        invalid.put("an unknown member", "{\"assertions\":[" + with(ok, "\"extra\":1") + "]}");
        invalid.put("an unknown top-level member", "{\"assertions\":[],\"extra\":1}");
        invalid.put("a 257-character string", "{\"assertions\":[" + assertion("hipaa.entity_type",
                "{\"state\":\"KNOWN\",\"value\":\"" + "x".repeat(257) + "\"}", observed()) + "]}");
        invalid.put("a subject with spaces", "{\"assertions\":[" + ok.replace("acme-corp", "acme corp") + "]}");
        invalid.put("a 600-character evidenceRef", "{\"assertions\":[" + with(ok, "\"evidenceRef\":\"doc:"
                + "a".repeat(596) + "\"") + "]}");
        invalid.put("a CRAWLED method", "{\"assertions\":[" + ok.replace("DECLARED", "CRAWLED") + "]}");
        invalid.put("a string factVersion", "{\"assertions\":[" + ok.replace("\"factVersion\":1", "\"factVersion\":\"1\"")
                + "]}");
        invalid.put("a numeric observedAt", "{\"assertions\":[" + ok.replaceFirst("\"observedAt\":\"[^\"]*\"",
                "\"observedAt\":1700000000") + "]}");
        invalid.put("a numeric factId", "{\"assertions\":[" + ok.replace("\"hipaa.covered_entity\"", "123") + "]}");
        invalid.put("a boolean verifierRef", "{\"assertions\":[" + with(ok, "\"verifierRef\":true") + "]}");
        invalid.put("a missing assertions member", "{}");
        invalid.put("a KNOWN value with no value", "{\"assertions\":[" + assertion("hipaa.covered_entity",
                "{\"state\":\"KNOWN\"}", observed()) + "]}");
        invalid.put("an ABSENT value with a value", "{\"assertions\":[" + assertion("hipaa.covered_entity",
                "{\"state\":\"ABSENT\",\"value\":true}", observed()) + "]}");
        for (Map.Entry<String, String> entry : invalid.entrySet()) {
            assertRefused(entry.getKey(), CONTEXTS, entry.getValue(), 400, "INVALID_REQUEST");
        }
        assertRefused("a tenantId member", CONTEXTS, "{\"tenantId\":\"" + TENANT_B.value() + "\",\"assertions\":[]}",
                400, "TENANT_ID_NOT_ALLOWED");
        assertRefused("a nested tenantId", SCOPES, "{\"regulations\":{\"tenantId\":\"x\"}}", 400,
                "TENANT_ID_NOT_ALLOWED");
        assertRefused("an unknown fact", CONTEXTS, "{\"assertions\":["
                + assertion("unknown.fact", "{\"state\":\"ABSENT\"}", observed()) + "]}", 422, "FACT_UNDEFINED");
        assertRefused("a fact no rule needs", CONTEXTS, "{\"assertions\":["
                + assertion("nist.system_in_scope", "{\"state\":\"KNOWN\",\"value\":true}", observed()) + "]}", 422,
                "FACT_NOT_REQUIRED");
        assertRefused("a wrongly typed value", CONTEXTS, "{\"assertions\":["
                + assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":\"yes\"}", observed()) + "]}", 422,
                "FACT_VALUE_INVALID");
        assertRefused("a value outside the enum", CONTEXTS, "{\"assertions\":["
                + assertion("hipaa.entity_type", "{\"state\":\"KNOWN\",\"value\":\"PREPAID_PLAN\"}", observed()) + "]}",
                422, "FACT_VALUE_INVALID");
        String realContext = id(post(CONTEXTS, tokenA(), context(observed())), "contextVersionId");
        assertRefused("a bad scope member", SCOPES, "{\"contextVersionId\":\"" + realContext
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"extra\":true}", 400, "INVALID_REQUEST");
        assertRefused("an uppercase prefix", SCOPES, "{\"contextVersionId\":\"" + realContext
                + "\",\"regulations\":{\"include\":[\"HIPAA\"]}}", 400, "INVALID_REQUEST");
        assertRefused("a numeric scope ref", SCOPES, "{\"contextVersionId\":\"" + realContext
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[{\"kind\":\"ENTITY\",\"ref\":7,"
                + "\"included\":true,\"reason\":\"r\"}]}", 400, "INVALID_REQUEST");
        assertRefused("a boolean scope reason", SCOPES, "{\"contextVersionId\":\"" + realContext
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[{\"kind\":\"ENTITY\",\"ref\":\"x\","
                + "\"included\":true,\"reason\":false}]}", 400, "INVALID_REQUEST");
        assertRefused("an unknown scope kind", SCOPES, "{\"contextVersionId\":\"" + realContext
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[{\"kind\":\"PLANET\",\"ref\":\"x\","
                + "\"included\":true,\"reason\":\"r\"}]}", 400, "INVALID_REQUEST");
        ResponseEntity<String> notAUuid = get(CONTEXTS + "/not-a-uuid", tokenA());
        assertThat(notAUuid.getStatusCode().value()).isEqualTo(400);
        assertThat(tree(notAUuid).path("code").asText()).isEqualTo("INVALID_REQUEST");
        assertValid("Problem", notAUuid);
        assertThat(get(CONTEXTS + "/" + UUID.randomUUID(), tokenA()).getStatusCode().value()).isEqualTo(404);
        assertThat(get(SCOPES + "/" + UUID.randomUUID(), tokenA()).getStatusCode().value()).isEqualTo(404);

        // Numbers stay exact, and an UNKNOWN value round-trips without a value member.
        String exact = "12345678901234567890.123456789";
        ResponseEntity<String> number = post(CONTEXTS, tokenA(), "{\"assertions\":["
                + assertion("hipaa.workforce_size", "{\"state\":\"KNOWN\",\"value\":" + exact + "}", observed()) + "]}");
        assertThat(number.getStatusCode().value()).isEqualTo(201);
        assertThat(tree(get(CONTEXTS + "/" + id(number, "contextVersionId"), tokenA())).path("assertions").get(0)
                .path("value").path("value").decimalValue()).isEqualByComparingTo(new java.math.BigDecimal(exact));
        assertValid("ContextResponse", number);
        ResponseEntity<String> unknown = post(CONTEXTS, tokenA(), "{\"assertions\":["
                + assertion("hipaa.covered_entity", "{\"state\":\"UNKNOWN\"}", observed()) + "]}");
        assertThat(unknown.getStatusCode().value()).isEqualTo(201);
        assertThat(tree(unknown).path("assertions").get(0).path("value").has("value")).isFalse();
        assertValid("ContextResponse", unknown);
    }

    @Test
    @Tag("CTX-03")
    void CTX03_scopeItemsAreStoredPinnedAndReturnedWithReasons() throws IOException {
        String contextId = id(post(CONTEXTS, tokenA(), context(observed())), "contextVersionId");
        String items = "[{\"kind\":\"ENTITY\",\"ref\":\"acme-corp\",\"included\":true,\"reason\":\"the covered entity\"},"
                + "{\"kind\":\"SYSTEM\",\"ref\":\"ehr-prod\",\"included\":true,\"reason\":\"holds ePHI\"},"
                + "{\"kind\":\"DATASET\",\"ref\":\"claims/2026\",\"included\":true,\"reason\":\"claims data\"},"
                + "{\"kind\":\"PROCESS\",\"ref\":\"billing\",\"included\":true,\"reason\":\"payment operations\"},"
                + "{\"kind\":\"LOCATION\",\"ref\":\"branch-7\",\"included\":false,\"reason\":\"no ePHI on site\"}]";
        ResponseEntity<String> created = post(SCOPES, tokenA(), "{\"contextVersionId\":\"" + contextId
                + "\",\"regulations\":{\"include\":[\"nist-800-53r5:ac-\",\"hipaa\"],\"exclude\":[\"hipaa:164.502(b)\"]},"
                + "\"items\":" + items + "}");
        assertThat(created.getStatusCode().value()).as(created.getBody()).isEqualTo(201);
        ResponseEntity<String> read = get(SCOPES + "/" + id(created, "scopeVersionId"), tokenA());
        JsonNode body = tree(read);
        assertThat(body.path("items")).isEqualTo(JSON.readTree(items));
        assertThat(body.path("contextVersionId").asText()).isEqualTo(contextId);
        assertThat(body.path("regulations").path("include")).extracting(JsonNode::asText)
                .containsExactly("hipaa", "nist-800-53r5:ac-");
        assertThat(body.path("regulations").path("exclude")).extracting(JsonNode::asText)
                .containsExactly("hipaa:164.502(b)");
        assertValid("ScopeResponse", read);

        String otherTenantsContext = id(post(CONTEXTS, tokenB(), context(observed())), "contextVersionId");
        assertRefused("another tenant's context", SCOPES, "{\"contextVersionId\":\"" + otherTenantsContext
                + "\",\"regulations\":{\"include\":[\"hipaa\"]}}", 404, "CONTEXT_NOT_FOUND");
        assertThat(get(CONTEXTS + "/" + otherTenantsContext, tokenA()).getStatusCode().value()).isEqualTo(404);
        assertThat(get(CONTEXTS + "/" + otherTenantsContext, tokenB()).getStatusCode().value()).isEqualTo(200);
        assertThat(get(SCOPES + "/" + id(created, "scopeVersionId"), tokenB()).getStatusCode().value())
                .isEqualTo(404);
        assertThat(get(CONTEXTS + "/" + contextId, "test:not-a-token").getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @Tag("CTX-07")
    void CTX07_clientLocationHeadersNeverBecomeFacts() throws IOException {
        String body = context(observed());
        ResponseEntity<String> plain = post(CONTEXTS, tokenA(), body);
        ResponseEntity<String> withHeaders = post(CONTEXTS, tokenA(), body, "X-Forwarded-For", "203.0.113.9",
                "Forwarded", "for=203.0.113.9;host=example.de", "CF-IPCountry", "DE", "X-Client-Geo", "DE-BE",
                "Accept-Language", "de-DE");
        assertThat(plain.getStatusCode().value()).as(plain.getBody()).isEqualTo(201);
        assertThat(withHeaders.getStatusCode().value()).as(withHeaders.getBody()).isEqualTo(201);

        JsonNode a = tree(plain);
        JsonNode b = tree(withHeaders);
        assertThat(b.path("assertions")).hasSize(2);
        assertThat(withoutIdsAndTimes(b)).isEqualTo(withoutIdsAndTimes(a));
        JsonNode stored = tree(get(CONTEXTS + "/" + b.path("contextVersionId").asText(), tokenA()));
        assertThat(stored).isEqualTo(b);
        assertThat(b.path("assertions")).extracting(n -> n.path("factId").asText())
                .containsExactly("hipaa.covered_entity", "hipaa.entity_type");
        assertThat(b.toString()).doesNotContain("203.0.113.9", "de-DE", "DE-BE");
    }

    @Test
    @Tag("DATA-31")
    void DATA31_aWorkerFailureCodeNeverReachesATenant() throws IOException {
        String marker = "zz-corrupt-rule-marker";
        ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(predicate("{\"op\":\"" + marker + "\"}")), List.of("nist:ac-9"));
        try {
            ResponseEntity<String> response = post(CONTEXTS, tokenA(), context(observed()));
            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
            assertThat(response.getBody()).doesNotContain("SCAN_RULE_INVALID", "scan-rule-invalid", "PINNED_VERSION",
                    marker, "The scan could not be completed");
            assertThat(tree(response).has("code")).isFalse();
            assertThat(tree(response).path("type").asText()).isEqualTo("urn:comply:problem:internal-error");
            assertValid("Problem", response);
        } finally {
            seedRuleset();
        }
    }

    /** Only ids and times may differ between two submissions of one body. */
    static JsonNode withoutIdsAndTimes(JsonNode response) {
        ObjectNode copy = response.deepCopy();
        copy.remove(List.of("contextVersionId", "createdAt"));
        copy.path("assertions").forEach(n -> ((ObjectNode) n).remove("receivedAt"));
        return copy;
    }
}
