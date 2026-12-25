package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.adapters.evals.ScenarioWorld.baseline;
import static io.github.mjh5153.comply.adapters.evals.ScenarioWorld.control;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.HashMap;
import java.util.Map;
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

/** GET carry-forward, POST carry-decisions and the publish counts over HTTP, seeded through ScenarioWorld. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"RKG-08", "RKG-09"})
class AdminCarryForwardControllerIT {
    static final ObjectMapper JSON = new ObjectMapper();
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "carry-reviewer", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "carry-publisher", "CATALOG_PUBLISHER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(null, headers), String.class);
    }

    JsonNode getJson(String path, String token) throws Exception {
        ResponseEntity<String> response = get(path, token);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        return JSON.readTree(response.getBody());
    }

    ResponseEntity<String> post(String path, String token, Object body) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        String json = body == null ? null : JSON.writeValueAsString(body);
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(json, headers), String.class);
    }

    static String carryForward(UUID draft) {
        return "/v1/admin/catalog-drafts/" + draft + "/carry-forward";
    }

    static String carryDecisions(UUID draft) {
        return "/v1/admin/catalog-drafts/" + draft + "/carry-decisions";
    }

    /** a1 released with a rule on nist:ac-1; a2 changes nist:ac-1, so its rule waits for a decision. */
    static UUID seedChangedUnitDraft() {
        ScenarioWorld world = new ScenarioWorld(DB);
        world.changedUnit();
        return world.draftId("a2");
    }

    /** a1 published with a rule on nist:ac-1; b1 (another request) approved with its own rule on nist:ac-2. */
    static UUID seedApprovedSecondRequestDraft() {
        ScenarioWorld world = new ScenarioWorld(DB);
        world.run("a1", "part-a", control("nist:ac-1", "Access policy"));
        world.propose("a1", "nist:ac-1", baseline("LOW"), "nist:ac-1");
        world.accept("a1", "nist:ac-1");
        world.released("a1");
        world.run("b1", "part-b", control("nist:ac-2", "Account management"));
        world.propose("b1", "nist:ac-2", baseline("MODERATE"), "nist:ac-2");
        world.accept("b1", "nist:ac-2");
        world.validate("b1");
        world.approve("b1");
        return world.draftId("b1");
    }

    @Test
    @Tag("RKG-08")
    void RKG08_getListsPendingAndPostRecordsADecision() throws Exception {
        UUID draft = seedChangedUnitDraft();
        JsonNode view = getJson(carryForward(draft), REVIEWER);
        assertConforms("CarryForward", view);
        assertThat(view.get("pending")).hasSize(1);
        JsonNode item = view.get("pending").get(0);
        assertThat(item.get("changeKind").asText()).isEqualTo("UNIT_CHANGED");
        assertThat(item.get("baseHash").asText()).matches("sha256:[0-9a-f]{64}");
        assertThat(item.get("predicate").isObject()).isTrue();
        assertThat(item.get("oldBody").path("title").asText()).isEqualTo("Access policy");
        assertThat(item.get("newBody").path("title").asText()).isEqualTo("Access policy, revised");
        assertThat(view.get("decided")).isEmpty();
        assertThat(view.get("counts").has("carriedIdentical")).isTrue();

        ResponseEntity<String> posted = post(carryDecisions(draft), REVIEWER,
                Map.of("unitLocator", item.get("unitLocator").asText(), "baseRuleId", item.get("baseRuleId").asText(),
                        "baseHash", item.get("baseHash").asText(), "decision", "KEEP", "reason", "EDITORIAL_ONLY"));
        assertThat(posted.getStatusCode().value()).as(posted.getBody()).isEqualTo(201);
        JsonNode decision = JSON.readTree(posted.getBody());
        assertConforms("CarryDecision", decision);
        assertThat(decision.get("decision").asText()).isEqualTo("KEEP");
        assertThat(decision.get("reason").asText()).isEqualTo("EDITORIAL_ONLY");
        assertThat(decision.get("unitLocator").asText()).isEqualTo(item.get("unitLocator").asText());

        JsonNode after = getJson(carryForward(draft), REVIEWER);
        assertConforms("CarryForward", after);
        assertThat(after.get("pending")).isEmpty();
        assertThat(after.get("decided")).hasSize(1);
        assertThat(after.get("decided").get(0).get("decision").get("decisionId").asText())
                .isEqualTo(decision.get("decisionId").asText());
    }

    @Test
    @Tag("RKG-08")
    void RKG08_staleHashIs409UnknownLocatorIs422WrongRoleIs403() throws Exception {
        UUID draft = seedChangedUnitDraft();
        JsonNode item = getJson(carryForward(draft), REVIEWER).get("pending").get(0);
        String locator = item.get("unitLocator").asText();
        Map<String, String> body = new HashMap<>(Map.of("unitLocator", locator,
                "baseRuleId", item.get("baseRuleId").asText(), "baseHash", "sha256:" + "0".repeat(64),
                "decision", "KEEP", "reason", "OTHER"));

        ResponseEntity<String> stale = post(carryDecisions(draft), REVIEWER, body);
        assertProblem(stale, 409, "CARRY_BASE_CHANGED");
        assertThat(stale.getBody()).doesNotContain(locator);

        body.put("baseHash", item.get("baseHash").asText());
        body.put("unitLocator", "nist:zz-99");
        ResponseEntity<String> notPending = post(carryDecisions(draft), REVIEWER, body);
        assertProblem(notPending, 422, "CARRY_NOT_PENDING");
        assertThat(notPending.getBody()).doesNotContain("zz-99");

        assertProblem(post(carryDecisions(draft), PUBLISHER, body), 403, "MISSING_ROLE");
        body.put("decision", "MAYBE");
        assertProblem(post(carryDecisions(draft), REVIEWER, body), 400, "INVALID_REQUEST");
        assertProblem(post(carryDecisions(draft), REVIEWER, null), 400, "INVALID_REQUEST");
        assertProblem(get(carryForward(UUID.randomUUID()), REVIEWER), 404, "DRAFT_NOT_FOUND");
        assertProblem(get("/v1/admin/catalog-drafts/not-a-uuid/carry-forward", REVIEWER), 400, "INVALID_REQUEST");
        assertThat(getJson(carryForward(draft), REVIEWER).get("decided")).isEmpty();
    }

    @Test
    @Tag("RKG-09")
    void RKG09_publishResponseCarriesTheCounts() throws Exception {
        UUID draft = seedApprovedSecondRequestDraft();
        ResponseEntity<String> response = post("/v1/admin/catalog-drafts/" + draft + "/publish", PUBLISHER, null);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        JsonNode published = JSON.readTree(response.getBody());
        assertConforms("ReviewResponse", published);
        // The shared test catalog holds other ITs' rules too, all carried unchanged: at least a1's.
        assertThat(published.get("carryForward").get("carriedIdentical").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(published.get("carryForward").get("accepted").asInt()).isEqualTo(1);
        assertThat(published.get("carryForward").get("retired").asInt()).isZero();
    }

    static void assertProblem(ResponseEntity<String> response, int status, String code) throws Exception {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(status);
        assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
        assertThat(JSON.readTree(response.getBody()).path("code").asText()).isEqualTo(code);
        assertConforms("Problem", JSON.readTree(response.getBody()));
    }

    /** The body matches its component in admin-catalog.yaml (TEST-17 over the new endpoints). */
    static void assertConforms(String component, JsonNode body) throws Exception {
        assertThat(AdminCatalogContractIT.schema(AdminCatalogContractIT.document(), component).validate(body))
                .as("%s %s", component, body).isEmpty();
    }
}
