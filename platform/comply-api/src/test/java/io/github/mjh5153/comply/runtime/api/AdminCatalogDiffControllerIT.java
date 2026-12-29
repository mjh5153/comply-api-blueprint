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

/** GET draft diff preview and stored version diff over HTTP, seeded through ScenarioWorld (RKG-22). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Implements({"RKG-22", "RKG-23"})
class AdminCatalogDiffControllerIT {
    static final ObjectMapper JSON = new ObjectMapper();
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "diff-reviewer", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "diff-publisher", "CATALOG_PUBLISHER");
    static final String NO_ROLE = TestTenantAuthenticator.tokenFor(OPERATOR, "diff-nobody");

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

    /** a1 is released; b1 (another request) is approved with a unit of its own. Returns the world. */
    static ScenarioWorld seedApprovedSecondRequest() {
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
        return world;
    }

    long diffUnitRows(String locator) {
        return DB.admin().sql("select count(*) from comply.catalog_diff_unit where locator = :l")
                .param("l", locator).query(Long.class).single();
    }

    @Test
    @Tag("RKG-22")
    void RKG22_previewReturnsTheDraftDiffAndWritesNothing() throws Exception {
        ScenarioWorld world = seedApprovedSecondRequest();
        String locator = world.loc("nist:ac-2");
        long before = diffUnitRows(locator);

        JsonNode preview = getJson("/v1/admin/catalog-drafts/" + world.draftId("b1") + "/diff", REVIEWER);

        AdminCarryForwardControllerIT.assertConforms("CatalogDiff", preview);
        assertThat(preview.get("kind").asText()).isEqualTo("DRAFT_PREVIEW");
        assertThat(preview.get("rulesIncluded").asBoolean()).isTrue();
        assertThat(preview.has("toCatalogVersionId")).isFalse();
        assertThat(preview.get("fromCatalogVersionId").asText()).startsWith("catalog_");
        assertThat(preview.get("units")).anySatisfy(u -> {
            assertThat(u.get("locator").asText()).isEqualTo(locator);
            assertThat(u.get("changeKind").asText()).isEqualTo("ADDED");
            assertThat(u.get("significanceReviewed").asBoolean()).isFalse();
        });
        assertThat(preview.get("rules")).anySatisfy(r -> {
            assertThat(r.get("unitLocator").asText()).isEqualTo(locator);
            assertThat(r.get("ruleChange").asText()).isEqualTo("NEW");
        });
        assertThat(preview.toString()).doesNotContain("Account management");
        assertThat(diffUnitRows(locator)).isEqualTo(before);
    }

    @Test
    @Tag("RKG-22")
    void RKG22_theStoredDiffOfAPublishedVersionIsReturned() throws Exception {
        ScenarioWorld world = seedApprovedSecondRequest();
        String locator = world.loc("nist:ac-2");
        UUID draft = world.draftId("b1");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(PUBLISHER);
        ResponseEntity<String> published = http.exchange("/v1/admin/catalog-drafts/" + draft + "/publish",
                HttpMethod.POST, new HttpEntity<>(null, headers), String.class);
        assertThat(published.getStatusCode().value()).as(published.getBody()).isEqualTo(200);
        String version = JSON.readTree(published.getBody()).get("catalogVersionId").asText();

        JsonNode stored = getJson("/v1/admin/catalog-versions/" + version + "/diff", REVIEWER);

        AdminCarryForwardControllerIT.assertConforms("CatalogDiff", stored);
        assertThat(stored.get("kind").asText()).isEqualTo("STORED");
        assertThat(stored.get("source").asText()).isEqualTo("PUBLISH");
        assertThat(stored.get("toCatalogVersionId").asText()).isEqualTo(version);
        assertThat(stored.get("normalizerVersion").asInt()).isEqualTo(1);
        assertThat(stored.get("computedAt").asText()).isNotBlank();
        assertThat(stored.get("units")).anySatisfy(u -> {
            assertThat(u.get("locator").asText()).isEqualTo(locator);
            assertThat(u.get("changeKind").asText()).isEqualTo("ADDED");
        });
        // A draft that is published is no longer previewable.
        AdminCarryForwardControllerIT.assertProblem(get("/v1/admin/catalog-drafts/" + draft + "/diff", REVIEWER),
                409, "ILLEGAL_TRANSITION");
    }

    @Test
    @Tag("RKG-22")
    void RKG22_previewOfAPublishedDraftIs409AndAnUnknownVersionIs404() throws Exception {
        ScenarioWorld world = new ScenarioWorld(DB);
        world.run("a1", "part-a", control("nist:ac-1", "Access policy"));
        world.propose("a1", "nist:ac-1", baseline("LOW"), "nist:ac-1");
        world.accept("a1", "nist:ac-1");
        String version = world.released("a1").catalogVersionId().value();

        ResponseEntity<String> published = get("/v1/admin/catalog-drafts/" + world.draftId("a1") + "/diff", REVIEWER);
        AdminCarryForwardControllerIT.assertProblem(published, 409, "ILLEGAL_TRANSITION");
        assertThat(JSON.readTree(published.getBody()).path("catalogVersionId").asText()).isEqualTo(version);
        AdminCarryForwardControllerIT.assertProblem(get("/v1/admin/catalog-drafts/" + UUID.randomUUID() + "/diff",
                REVIEWER), 404, "DRAFT_NOT_FOUND");
        AdminCarryForwardControllerIT.assertProblem(get("/v1/admin/catalog-versions/catalog_1999_01_01_1/diff",
                REVIEWER), 404, "DIFF_NOT_FOUND");
        AdminCarryForwardControllerIT.assertProblem(get("/v1/admin/catalog-versions/not-a-version/diff", REVIEWER),
                400, "INVALID_REQUEST");
        AdminCarryForwardControllerIT.assertProblem(get("/v1/admin/catalog-drafts/not-a-uuid/diff", REVIEWER), 400,
                "INVALID_REQUEST");
    }

    @Test
    @Tag("RKG-22")
    void RKG22_aCallerWithoutACatalogRoleIs403() throws Exception {
        ScenarioWorld world = seedApprovedSecondRequest();
        AdminCarryForwardControllerIT.assertProblem(
                get("/v1/admin/catalog-drafts/" + world.draftId("b1") + "/diff", NO_ROLE), 403, "MISSING_ROLE");
        AdminCarryForwardControllerIT.assertProblem(get("/v1/admin/catalog-versions/catalog_1999_01_01_1/diff",
                NO_ROLE), 403, "MISSING_ROLE");
        assertThat(get("/v1/admin/catalog-drafts/" + world.draftId("b1") + "/diff", PUBLISHER).getStatusCode().value())
                .isEqualTo(200);
    }

    ResponseEntity<String> post(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(null, headers), String.class);
    }

    @Test
    @Tag("RKG-23")
    void RKG23_backfillNeedsThePublisherRoleAndReturnsTheCount() throws Exception {
        AdminCarryForwardControllerIT.assertProblem(post("/v1/admin/catalog-diffs/backfill", REVIEWER), 403,
                "MISSING_ROLE");

        ResponseEntity<String> ok = post("/v1/admin/catalog-diffs/backfill", PUBLISHER);

        assertThat(ok.getStatusCode().value()).as(ok.getBody()).isEqualTo(200);
        JsonNode body = JSON.readTree(ok.getBody());
        AdminCarryForwardControllerIT.assertConforms("BackfillResponse", body);
        assertThat(body.get("written").isInt()).isTrue();
    }
}
