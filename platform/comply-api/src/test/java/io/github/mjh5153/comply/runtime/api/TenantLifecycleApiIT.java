package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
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
import org.yaml.snakeyaml.Yaml;

/** Legal holds, tenant deletion and TENANT_NOT_ACTIVE through the API, validated against openapi/lifecycle.yaml. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"INV-14", "DATA-15", "DEC-DISPOSER-ROLE"})
class TenantLifecycleApiIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
        Login disposer = ApiTestDatabase.DB.loginAs("data_disposer");
        registry.add("COMPLY_DISPOSER_DB_URL", disposer::url);
        registry.add("COMPLY_DISPOSER_DB_USERNAME", disposer::username);
        registry.add("COMPLY_DISPOSER_DB_PASSWORD", disposer::password);
    }

    @Autowired
    TestRestTemplate http;

    static String operator() {
        return TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", "DATA_DISPOSER");
    }

    static TenantId seeded() {
        TenantId id = TenantId.of(UUID.randomUUID().toString());
        ApiTestDatabase.DB.seedTenant(id, "ACTIVE");
        return id;
    }

    ResponseEntity<String> call(HttpMethod method, String path, String bearer, String json) {
        return ScanIntake.send(http, method, path, bearer, json, null);
    }

    static void assertValid(String component, ResponseEntity<String> response) throws IOException {
        JsonNode document;
        try (InputStream in = TenantLifecycleApiIT.class.getResourceAsStream("/openapi/lifecycle.yaml")) {
            document = ContextScopeApiIT.JSON.valueToTree(new Yaml().load(in));
        }
        ObjectNode root = document.deepCopy();
        root.put("$schema", "https://json-schema.org/draft/2020-12/schema");
        root.put("$ref", "#/components/schemas/" + component);
        JsonSchema schema = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012).getSchema(root);
        assertThat(schema.validate(ContextScopeApiIT.tree(response))).as("%s %s", component, response.getBody())
                .isEmpty();
    }

    static String code(ResponseEntity<String> response) throws IOException {
        return ContextScopeApiIT.tree(response).path("code").asText();
    }

    static String holds(TenantId t) {
        return "/v1/admin/tenants/" + t.value() + "/holds";
    }

    static String deletion(TenantId t) {
        return "/v1/admin/tenants/" + t.value() + "/deletion";
    }

    @Test
    @Tag("DATA-15")
    void DATA15_requestThenRepeatThenNotActive() throws Exception {
        TenantId tenant = seeded();
        String own = TestTenantAuthenticator.tokenFor(tenant, "alice");

        ResponseEntity<String> first = call(HttpMethod.POST, deletion(tenant), operator(), null);
        ResponseEntity<String> again = call(HttpMethod.POST, deletion(tenant), operator(), null);

        assertThat(first.getStatusCode().value()).as(first.getBody()).isEqualTo(202);
        assertValid("DeletionReport", first);
        assertThat(ContextScopeApiIT.tree(first).path("state").asText()).isEqualTo("REQUESTED");
        assertThat(again.getStatusCode().value()).as(again.getBody()).isEqualTo(200);
        assertValid("DeletionReport", again);
        assertThat(ContextScopeApiIT.tree(again).path("requestedAt").asText())
                .isEqualTo(ContextScopeApiIT.tree(first).path("requestedAt").asText());

        ResponseEntity<String> scan = call(HttpMethod.POST, "/v1/scans", own, "{}");
        ResponseEntity<String> me = call(HttpMethod.GET, "/v1/me", own, null);
        assertThat(scan.getStatusCode().value()).as(scan.getBody()).isEqualTo(403);
        assertThat(code(scan)).isEqualTo("TENANT_NOT_ACTIVE");
        assertValid("Problem", scan);
        assertThat(me.getStatusCode().value()).as(me.getBody()).isEqualTo(403);
        assertThat(code(me)).isEqualTo("TENANT_NOT_ACTIVE");

        ResponseEntity<String> report = call(HttpMethod.GET, deletion(tenant), operator(), null);
        assertThat(report.getStatusCode().value()).as(report.getBody()).isEqualTo(200);
        assertValid("DeletionReport", report);
    }

    @Test
    @Tag("INV-14")
    void INV14_deletionUnderHoldIs409() throws Exception {
        TenantId tenant = seeded();
        ResponseEntity<String> hold = call(HttpMethod.POST, holds(tenant), operator(), "{\"reasonCode\":\"LITIGATION\"}");
        assertThat(hold.getStatusCode().value()).as(hold.getBody()).isEqualTo(201);

        ResponseEntity<String> refused = call(HttpMethod.POST, deletion(tenant), operator(), null);

        assertThat(refused.getStatusCode().value()).as(refused.getBody()).isEqualTo(409);
        assertThat(code(refused)).isEqualTo("LEGAL_HOLD");
        assertValid("Problem", refused);
        String holdId = ContextScopeApiIT.id(hold, "holdId");
        ResponseEntity<String> released = call(HttpMethod.POST, holds(tenant) + "/" + holdId + "/release", operator(),
                null);
        assertThat(released.getStatusCode().value()).as(released.getBody()).isEqualTo(200);
        ResponseEntity<String> accepted = call(HttpMethod.POST, deletion(tenant), operator(), null);
        assertThat(accepted.getStatusCode().value()).as(accepted.getBody()).isEqualTo(202);
    }

    @Test
    @Tag("INV-14")
    void INV14_holdLifecycle() throws Exception {
        TenantId tenant = seeded();

        ResponseEntity<String> placed = call(HttpMethod.POST, holds(tenant), operator(), "{\"reasonCode\":\"LITIGATION\"}");

        assertThat(placed.getStatusCode().value()).as(placed.getBody()).isEqualTo(201);
        assertValid("Hold", placed);
        String holdId = ContextScopeApiIT.id(placed, "holdId");
        assertThat(placed.getHeaders().getLocation().toString()).isEqualTo(holds(tenant) + "/" + holdId);
        assertThat(ContextScopeApiIT.tree(placed).has("releasedAt")).isFalse();

        ResponseEntity<String> released = call(HttpMethod.POST, holds(tenant) + "/" + holdId + "/release", operator(),
                null);
        ResponseEntity<String> releasedAgain = call(HttpMethod.POST, holds(tenant) + "/" + holdId + "/release",
                operator(), null);

        assertThat(released.getStatusCode().value()).as(released.getBody()).isEqualTo(200);
        assertValid("Hold", released);
        assertThat(ContextScopeApiIT.tree(released).path("releasedAt").asText()).isNotBlank();
        assertThat(releasedAgain.getStatusCode().value()).as(releasedAgain.getBody()).isEqualTo(200);
        assertThat(ContextScopeApiIT.tree(releasedAgain)).isEqualTo(ContextScopeApiIT.tree(released));

        ResponseEntity<String> noReason = call(HttpMethod.POST, holds(tenant), operator(), "{}");
        assertThat(noReason.getStatusCode().value()).as(noReason.getBody()).isEqualTo(400);
        assertThat(code(noReason)).isEqualTo("INVALID_REQUEST");
    }

    @Test
    @Tag("DEC-DISPOSER-ROLE")
    void DECDISPOSERROLE_adminEndpointsRequireTheRole() throws Exception {
        TenantId tenant = seeded();
        String holdId = UUID.randomUUID().toString();
        String wrongRole = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "ops", "OUTBOX_RELAY");
        String otherTenant = TestTenantAuthenticator.tokenFor(tenant, "alice", "DATA_DISPOSER");

        for (String bearer : new String[] {wrongRole, otherTenant}) {
            java.util.List<ResponseEntity<String>> responses = java.util.List.of(
                    call(HttpMethod.POST, holds(tenant), bearer, "{\"reasonCode\":\"LITIGATION\"}"),
                    call(HttpMethod.POST, holds(tenant) + "/" + holdId + "/release", bearer, null),
                    call(HttpMethod.POST, deletion(tenant), bearer, null),
                    call(HttpMethod.GET, deletion(tenant), bearer, null));
            for (ResponseEntity<String> response : responses) {
                assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(403);
                assertThat(code(response)).isEqualTo("NOT_OPERATOR");
                assertValid("Problem", response);
            }
        }
    }

    @Test
    @Tag("DATA-15")
    void DATA15_unknownTenantHoldAndDeletionAre404() throws Exception {
        TenantId unknown = TenantId.of(UUID.randomUUID().toString());
        TenantId known = seeded();

        ResponseEntity<String> holdOnUnknown = call(HttpMethod.POST, holds(unknown), operator(),
                "{\"reasonCode\":\"LITIGATION\"}");
        ResponseEntity<String> deleteUnknown = call(HttpMethod.POST, deletion(unknown), operator(), null);
        ResponseEntity<String> unknownHold = call(HttpMethod.POST,
                holds(known) + "/" + UUID.randomUUID() + "/release", operator(), null);
        ResponseEntity<String> noDeletion = call(HttpMethod.GET, deletion(known), operator(), null);
        ResponseEntity<String> malformed = call(HttpMethod.POST, "/v1/admin/tenants/not-a-uuid/deletion", operator(),
                null);

        assertThat(holdOnUnknown.getStatusCode().value()).as(holdOnUnknown.getBody()).isEqualTo(404);
        assertThat(code(holdOnUnknown)).isEqualTo("TENANT_NOT_FOUND");
        assertThat(deleteUnknown.getStatusCode().value()).as(deleteUnknown.getBody()).isEqualTo(404);
        assertThat(code(deleteUnknown)).isEqualTo("TENANT_NOT_FOUND");
        assertThat(unknownHold.getStatusCode().value()).as(unknownHold.getBody()).isEqualTo(404);
        assertThat(code(unknownHold)).isEqualTo("HOLD_NOT_FOUND");
        assertThat(noDeletion.getStatusCode().value()).as(noDeletion.getBody()).isEqualTo(404);
        assertThat(code(noDeletion)).isEqualTo("DELETION_NOT_FOUND");
        assertThat(malformed.getStatusCode().value()).as(malformed.getBody()).isEqualTo(400);
        assertThat(code(malformed)).isEqualTo("INVALID_REQUEST");
        assertValid("Problem", malformed);
    }
}
