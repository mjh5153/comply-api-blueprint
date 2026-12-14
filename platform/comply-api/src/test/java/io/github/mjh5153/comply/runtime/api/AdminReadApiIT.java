package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.web.ReadCursor;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"comply.ai.proposals.enabled=true", AiTestConfiguration.MODEL_ID,
                AiTestConfiguration.LOCATION, AiTestConfiguration.INPUT_RATE, AiTestConfiguration.OUTPUT_RATE})
@ActiveProfiles("test")
@Import(AiTestConfiguration.class)
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05", "RGW-API-07"})
class AdminReadApiIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-1", "CATALOG_PUBLISHER");
    static final ObjectMapper JSON = new ObjectMapper();
    static final String BODY = "{\"schemaVersion\":\"rule-proposal/1\",\"unitLocator\":\"nist:ac-1\","
            + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"MEDIUM\"},"
            + "\"supportingLocators\":[\"nist:ac-1\",\"nist:catalog\",\"nist:missing\"]}";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    static Instant window() {
        return Instant.parse("2300-01-01T00:00:00Z")
                .plusSeconds(ThreadLocalRandom.current().nextLong(1, 1_000_000_000L) * 100);
    }

    static String after(Instant instant) {
        return ReadCursor.draft(new DraftKey(instant, new UUID(0, 0)));
    }

    ResponseEntity<String> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return http.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), String.class);
    }

    static void assertOk(ResponseEntity<String> response, String component) throws IOException {
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
        JsonNode document = AdminCatalogContractIT.document();
        assertThat(AdminCatalogContractIT.schema(document, component).validate(JSON.readTree(response.getBody())))
                .as(response.getBody()).isEmpty();
    }

    static void assertReadProblem(ResponseEntity<String> response, int status, String code) {
        AiTestConfiguration.assertProblem(response, status, code);
        assertThat(response.getHeaders().getCacheControl()).isEqualTo("no-store");
    }

    static void decision(UUID draftId, String action, String outcome, String findings, int secondsAgo) {
        DB.admin().sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (:id, :d, :a, :o, 'reviewer-it', 'CATALOG_REVIEWER', now() - make_interval(secs => :ago),
                    cast(:f as text[]))""")
                .param("id", UUID.randomUUID()).param("d", draftId).param("a", action).param("o", outcome)
                .param("f", findings).param("ago", secondsAgo).update();
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-07")
    void RGWAPI01_RGWAPI07_draftListPagesNewestFirstWithAnOpaqueCursor() throws IOException {
        Instant w = window();
        UUID d0 = SEEDS.nistDraftCreatedAt(w).draftId();
        UUID d1 = SEEDS.nistDraftCreatedAt(w.plusSeconds(1)).draftId();
        UUID d2 = SEEDS.nistDraftCreatedAt(w.plusSeconds(2)).draftId();
        AgentSeeds.stagedProposalOn(DB, d2, "AI_PROPOSED", BODY);
        String start = after(w.plusSeconds(3));

        ResponseEntity<String> first = get("/v1/admin/catalog-drafts?limit=2&cursor=" + start, REVIEWER);
        assertOk(first, "DraftPage");
        JsonNode page = AiTestConfiguration.json(first);
        assertThat(page.at("/items/0/draftId").asText()).isEqualTo(d2.toString());
        assertThat(page.at("/items/1/draftId").asText()).isEqualTo(d1.toString());
        assertThat(page.at("/items/0/state").asText()).isEqualTo("DRAFT_AI_PROPOSED");
        assertThat(page.at("/items/0/sourceId").asText()).isEqualTo("nist-sp-800-53-r5");
        assertThat(page.at("/items/0/proposalCounts/aiProposed").asLong()).isEqualTo(1);
        assertThat(page.at("/items/0/sourcePublished").isNull()).isTrue();
        assertThat(page.path("nextCursor").asText()).isNotEmpty();

        ResponseEntity<String> second = get("/v1/admin/catalog-drafts?limit=2&cursor="
                + page.path("nextCursor").asText(), REVIEWER);
        assertOk(second, "DraftPage");
        assertThat(AiTestConfiguration.json(second).at("/items/0/draftId").asText()).isEqualTo(d0.toString());

        ResponseEntity<String> filtered = get("/v1/admin/catalog-drafts?state=DRAFT_AI_PROPOSED&limit=1&cursor="
                + start, PUBLISHER);
        assertOk(filtered, "DraftPage");
        assertThat(AiTestConfiguration.json(filtered).at("/items/0/draftId").asText()).isEqualTo(d2.toString());

        ResponseEntity<String> defaults = get("/v1/admin/catalog-drafts", REVIEWER);
        assertOk(defaults, "DraftPage");
        assertThat(AiTestConfiguration.json(defaults).path("items").size()).isBetween(1, 25);
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-03")
    @Tag("RGW-API-07")
    void RGWAPI01_RGWAPI03_RGWAPI07_badParametersAreInvalidRequests() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        String drafts = "/v1/admin/catalog-drafts?";
        String proposals = "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=summary&";
        List<String> bad = List.of(drafts + "limit=0", drafts + "limit=101", drafts + "limit=abc", drafts + "limit=",
                drafts + "limit=1.5", drafts + "limit=-1", drafts + "limit=007", drafts + "state=", drafts + "state=NOPE",
                drafts + "cursor=!!!", drafts + "cursor=" + ReadCursor.proposal(new ProposalKey("nist:a", UUID.randomUUID())),
                proposals + "limit=0", proposals + "status=", proposals + "status=PUBLISHED",
                proposals + "cursor=" + after(Instant.EPOCH),
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=full",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=",
                "/v1/admin/catalog-drafts/not-a-uuid",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/not-a-uuid");
        for (String path : bad) {
            ResponseEntity<String> response = get(path, REVIEWER);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(400);
            assertReadProblem(response, 400, "INVALID_REQUEST");
        }
    }

    @Test
    @Tag("RGW-API-02")
    @Tag("RGW-API-07")
    void RGWAPI02_RGWAPI07_draftDetailShowsLatestValidationAndDraftHistory() throws IOException {
        UUID draftId = SEEDS.nistDraft().draftId();
        decision(draftId, "VALIDATE", "FAILED", "{LOCATOR_MISSING}", 60);
        decision(draftId, "VALIDATE", "SUCCEEDED", "{}", 30);
        SEEDS.approve(draftId, "reviewer-a");

        ResponseEntity<String> response = get("/v1/admin/catalog-drafts/" + draftId, PUBLISHER);

        assertOk(response, "DraftDetail");
        JsonNode body = AiTestConfiguration.json(response);
        assertThat(body.at("/draft/draftId").asText()).isEqualTo(draftId.toString());
        assertThat(body.at("/draft/state").asText()).isEqualTo("HUMAN_APPROVED");
        assertThat(body.at("/latestValidation/outcome").asText()).isEqualTo("SUCCEEDED");
        assertThat(body.path("history").findValuesAsText("action")).containsExactly("VALIDATE", "VALIDATE", "APPROVE");
        assertThat(body.at("/history/0/findings/0").asText()).isEqualTo("LOCATOR_MISSING");

        assertReadProblem(get("/v1/admin/catalog-drafts/" + UUID.randomUUID(), REVIEWER), 404, "DRAFT_NOT_FOUND");
    }

    @Test
    @Tag("RGW-API-03")
    @Tag("RGW-API-07")
    void RGWAPI03_RGWAPI07_proposalSummariesPageByLocatorAndTheFullListIsUnchanged() throws IOException {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.extraProposal(DB, staged, "nist:catalog", "VERIFIER_FAILED",
                "[{\"code\":\"NOT_ENTAILED\",\"locator\":\"nist:catalog\"}]");
        AgentSeeds.extraProposal(DB, staged, "nist:zz", "AI_PROPOSED", "[]");
        String base = "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals";

        ResponseEntity<String> first = get(base + "?view=summary&limit=2", REVIEWER);
        assertOk(first, "ProposalSummaryPage");
        JsonNode page = AiTestConfiguration.json(first);
        assertThat(page.path("draftId").asText()).isEqualTo(staged.draftId().toString());
        assertThat(page.path("items").findValuesAsText("unitLocator")).containsExactly("nist:ac-1", "nist:catalog");
        assertThat(page.at("/items/0/confidence/predicate").asText()).isEqualTo("HIGH");
        assertThat(page.at("/items/0/confidence/citation").asText()).isEqualTo("MEDIUM");
        assertThat(page.at("/items/1/findingCount").asInt()).isEqualTo(1);

        ResponseEntity<String> second = get(base + "?view=summary&limit=2&cursor=" + page.path("nextCursor").asText(),
                PUBLISHER);
        assertOk(second, "ProposalSummaryPage");
        assertThat(AiTestConfiguration.json(second).path("items").findValuesAsText("unitLocator"))
                .containsExactly("nist:zz");
        assertThat(AiTestConfiguration.json(second).path("nextCursor").isNull()).isTrue();

        ResponseEntity<String> failed = get(base + "?view=summary&status=VERIFIER_FAILED", REVIEWER);
        assertThat(AiTestConfiguration.json(failed).path("items").findValuesAsText("unitLocator"))
                .containsExactly("nist:catalog");

        ResponseEntity<String> full = get(base, REVIEWER);
        assertThat(full.getStatusCode().value()).isEqualTo(200);
        assertThat(AdminCatalogContractIT.schema(AdminCatalogContractIT.document(), "ProposalListResponse")
                .validate(JSON.readTree(full.getBody()))).isEmpty();

        assertReadProblem(get("/v1/admin/catalog-drafts/" + UUID.randomUUID() + "/ai-proposals?view=summary",
                REVIEWER), 404, "DRAFT_NOT_FOUND");
    }

    @Test
    @Tag("RGW-API-04")
    @Tag("RGW-API-07")
    void RGWAPI04_RGWAPI07_proposalDetailShowsEvidenceProvenanceAndHistoryOnly() throws IOException {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.rejectProposal(DB, staged);

        ResponseEntity<String> response = get("/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/"
                + staged.proposalId(), REVIEWER);

        assertOk(response, "ProposalDetail");
        JsonNode body = AiTestConfiguration.json(response);
        List<String> fields = new ArrayList<>();
        body.fieldNames().forEachRemaining(fields::add);
        assertThat(fields).containsExactly("proposalId", "draftId", "unitLocator", "status", "proposal", "findings",
                "citedUnits", "history", "modelId", "promptVersion", "stagedAt");
        assertThat(body.path("status").asText()).isEqualTo("REJECTED");
        assertThat(body.at("/proposal/schemaVersion").asText()).isEqualTo("rule-proposal/1");
        assertThat(body.path("citedUnits").findValuesAsText("locator"))
                .containsExactly("nist:ac-1", "nist:catalog", "nist:missing");
        assertThat(body.at("/citedUnits/0/kind").asText()).isEqualTo("CONTROL");
        assertThat(body.at("/citedUnits/0/body/title").asText()).isEqualTo("Policy and Procedures");
        assertThat(body.at("/citedUnits/2/body").isNull()).isTrue();
        assertThat(body.path("modelId").asText()).isEqualTo("scripted-model");
        assertThat(body.path("promptVersion").asText()).isEqualTo("rule-proposal.v1");
        assertThat(body.at("/history/0/action").asText()).isEqualTo("REJECT_PROPOSAL");
        assertThat(body.at("/history/0/reason").asText()).isEqualTo("NOT_ENTAILED");
    }

    @Test
    @Tag("RGW-API-05")
    void RGWAPI05_readsAreForReviewersAndPublishersOfTheOperatorTenant() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        TenantId customer = TenantId.of(UUID.randomUUID().toString());
        DB.seedTenant(customer, "ACTIVE");
        String tenantUser = TestTenantAuthenticator.tokenFor(customer, "reviewer-1", "CATALOG_REVIEWER");
        String noRole = TestTenantAuthenticator.tokenFor(OPERATOR, "operator-1");
        List<String> paths = List.of("/v1/admin/catalog-drafts?limit=1&cursor=" + after(window()),
                "/v1/admin/catalog-drafts/" + staged.draftId(),
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals?view=summary",
                "/v1/admin/catalog-drafts/" + staged.draftId() + "/ai-proposals/" + staged.proposalId());
        for (String path : paths) {
            ResponseEntity<String> tenant = get(path, tenantUser);
            assertThat(tenant.getStatusCode().value()).as(path).isEqualTo(403);
            assertReadProblem(tenant, 403, "NOT_OPERATOR");
            ResponseEntity<String> missing = get(path, noRole);
            assertThat(missing.getStatusCode().value()).as(path).isEqualTo(403);
            assertReadProblem(missing, 403, "MISSING_ROLE");
            assertThat(get(path, PUBLISHER).getStatusCode().value()).as(path).isEqualTo(200);
            assertThat(get(path, REVIEWER).getStatusCode().value()).as(path).isEqualTo(200);
        }
    }

    @Test
    @Tag("RGW-API-05")
    @Tag("RGW-API-07")
    void RGWAPI05_RGWAPI07_roleIsCheckedBeforeParametersOnEveryReadRoute() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        TenantId customer = TenantId.of(UUID.randomUUID().toString());
        DB.seedTenant(customer, "ACTIVE");
        String tenantUser = TestTenantAuthenticator.tokenFor(customer, "reviewer-1", "CATALOG_REVIEWER");
        String noRole = TestTenantAuthenticator.tokenFor(OPERATOR, "operator-1");
        String drafts = "/v1/admin/catalog-drafts";
        List<String> paths = List.of(drafts + "?limit=0&cursor=!!!",
                drafts + "/not-a-uuid",
                drafts + "/" + staged.draftId() + "/ai-proposals?view=bogus&limit=0&cursor=!!!",
                drafts + "/" + staged.draftId() + "/ai-proposals/not-a-uuid");
        for (String path : paths) {
            ResponseEntity<String> tenant = get(path, tenantUser);
            assertThat(tenant.getStatusCode().value()).as(path).isEqualTo(403);
            assertReadProblem(tenant, 403, "NOT_OPERATOR");
            ResponseEntity<String> missing = get(path, noRole);
            assertThat(missing.getStatusCode().value()).as(path).isEqualTo(403);
            assertReadProblem(missing, 403, "MISSING_ROLE");
        }
    }

    @Test
    @Tag("RGW-API-05")
    void RGWAPI05_unknownAndCrossDraftProposalsGetTheSame404() {
        AgentSeeds.Staged a = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.Staged b = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        List<String> paths = List.of(
                "/v1/admin/catalog-drafts/" + a.draftId() + "/ai-proposals/" + b.proposalId(),
                "/v1/admin/catalog-drafts/" + a.draftId() + "/ai-proposals/" + UUID.randomUUID(),
                "/v1/admin/catalog-drafts/" + UUID.randomUUID() + "/ai-proposals/" + a.proposalId());
        Set<String> bodies = new HashSet<>();
        for (String path : paths) {
            ResponseEntity<String> response = get(path, REVIEWER);
            assertThat(response.getStatusCode().value()).as(path).isEqualTo(404);
            assertReadProblem(response, 404, "PROPOSAL_NOT_FOUND");
            bodies.add(response.getBody());
        }
        assertThat(bodies).as("one indistinguishable body").hasSize(1);
    }
}
