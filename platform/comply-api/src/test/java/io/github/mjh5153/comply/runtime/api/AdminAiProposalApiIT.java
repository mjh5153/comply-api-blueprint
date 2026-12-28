package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.testing.ScriptedModelGateway;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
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
@Implements({"FR-06", "DOM-04", "AC-05", "ARCH-18", "RGW-API-10", "RGW-API-11"})
class AdminAiProposalApiIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final ObjectMapper JSON = new ObjectMapper();
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-1", "CATALOG_REVIEWER");
    static final String SECOND_REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "reviewer-2", "CATALOG_REVIEWER");
    static final String PUBLISHER = TestTenantAuthenticator.tokenFor(OPERATOR, "publisher-1", "CATALOG_PUBLISHER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;
    @Autowired
    ScriptedModelGateway model;

    @BeforeEach
    void resetModel() {
        model.reset();
    }

    ResponseEntity<String> exchange(HttpMethod method, String path, String token, String json) {
        return AiTestConfiguration.exchange(http, method, path, token, json);
    }

    static final String ACCEPT = "{\"reason\": \"ENTAILED_AS_CITED\"}";

    static void assertProblem(ResponseEntity<String> response, int status, String code) {
        AiTestConfiguration.assertProblem(response, status, code);
    }

    /**
     * The rules the draft's own publication accepted. Carry-forward (RKG-0) also copies earlier rulesets' rules on
     * the shared nist source into the new ruleset, and which earlier rules exist depends on the order the test classes
     * share the database in, so the ruleset's rule_count is not this draft's alone.
     */
    static long acceptedRulesPublishedFor(UUID draft) {
        return DB.admin().sql("SELECT count(*) FROM comply.catalog_rule c "
                        + "JOIN comply.ruleset_version r ON r.ruleset_version_id = c.ruleset_version_id "
                        + "JOIN comply.catalog_version v ON v.catalog_version_id = r.catalog_version_id "
                        + "WHERE v.draft_id = :d AND c.origin = 'ACCEPTED'").param("d", draft).query(Long.class).single();
    }

    @Test
    @Tag("FR-06")
    @Tag("DOM-04")
    @Tag("AC-05")
    void FR06_DOM04_AC05_onlyHumanAcceptedProposalsArePublishedAsRules() throws IOException {
        long rulesBefore = SEEDS.count("catalog_rule");
        UUID draft = SEEDS.nistDraft().draftId();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.PASS);

        JsonNode started = JSON.readTree(exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null).getBody());
        assertThat(started.get("state").asText()).isEqualTo("STAGED");
        assertThat(started.get("reason").isNull()).isTrue();
        assertThat(started.get("proposalIds")).hasSize(1);
        assertThat(started.get("outcome").asText()).isEqualTo("PROPOSED");
        assertThat(started.get("impactCounts").toString())
                .isEqualTo("{\"NEW\":1,\"SUBSTANTIVE\":0,\"EDITORIAL\":0,\"UNCHANGED\":0}");
        // a run stages only: the draft is DRAFT_AI_PROPOSED and no rule exists yet (DOM-04)
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_AI_PROPOSED");
        assertThat(SEEDS.count("catalog_rule")).isEqualTo(rulesBefore);

        JsonNode listed = JSON.readTree(exchange(HttpMethod.GET, draft + "/ai-proposals", REVIEWER, null).getBody());
        JsonNode proposal = listed.get("proposals").get(0);
        assertThat(proposal.get("status").asText()).isEqualTo("AI_PROPOSED");
        assertThat(proposal.get("proposal").get("schemaVersion").asText()).isEqualTo("rule-proposal/1");
        String proposalId = proposal.get("proposalId").asText();

        // validating before a decision is refused with PROPOSAL_UNDECIDED (AC-05)
        JsonNode undecided = JSON.readTree(exchange(HttpMethod.POST, draft + "/validate", REVIEWER, null).getBody());
        assertThat(undecided.get("outcome").asText()).isEqualTo("FAILED");
        assertThat(undecided.get("findings")).extracting(JsonNode::asText).containsExactly("PROPOSAL_UNDECIDED");

        ResponseEntity<String> accepted = exchange(HttpMethod.POST,
                draft + "/ai-proposals/" + proposalId + "/accept", REVIEWER, ACCEPT);
        assertThat(accepted.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(accepted.getBody()).get("status").asText()).isEqualTo("ACCEPTED");
        assertProblem(exchange(HttpMethod.POST,
                draft + "/ai-proposals/" + proposalId + "/reject", REVIEWER, "{\"reason\": \"OTHER\"}"),
                409, "ILLEGAL_TRANSITION");

        assertThat(exchange(HttpMethod.POST, draft + "/validate", REVIEWER, null).getStatusCode().value()).isEqualTo(200);
        assertThat(exchange(HttpMethod.POST, draft + "/approve", SECOND_REVIEWER, null).getStatusCode().value())
                .isEqualTo(200);
        assertThat(exchange(HttpMethod.POST, draft + "/publish", PUBLISHER, null).getStatusCode().value()).isEqualTo(200);
        assertThat(acceptedRulesPublishedFor(draft)).isEqualTo(1);
    }

    @Test
    @Tag("FR-06")
    void FR06_proposalErrorsAreProblems() {
        UUID draft = SEEDS.nistDraft().draftId();
        assertProblem(exchange(HttpMethod.POST,
                draft + "/ai-proposals/" + UUID.randomUUID() + "/accept", REVIEWER, ACCEPT), 404, "PROPOSAL_NOT_FOUND");
        assertProblem(exchange(HttpMethod.POST,
                UUID.randomUUID() + "/ai-proposals", REVIEWER, null), 404, "DRAFT_NOT_FOUND");
        assertProblem(exchange(HttpMethod.GET,
                UUID.randomUUID() + "/ai-proposals", REVIEWER, null), 404, "DRAFT_NOT_FOUND");
        assertProblem(exchange(HttpMethod.POST, draft + "/ai-proposals", PUBLISHER, null),
                403, "MISSING_ROLE");
        assertProblem(exchange(HttpMethod.POST,
                draft + "/ai-proposals/" + UUID.randomUUID() + "/reject", REVIEWER, "{\"reason\": \"nope\"}"),
                400, "INVALID_REQUEST");
    }

    @Test
    @Tag("AC-05")
    @Tag("ARCH-18")
    void AC05_ARCH18_aVerifierFailedProposalBlocksPublicationUntilAHumanRejectsIt() throws IOException {
        UUID draft = SEEDS.nistDraft().draftId();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.fail("NOT_ENTAILED", "nist:ac-1"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.fail("NOT_ENTAILED", "nist:ac-1"));
        JsonNode started = JSON.readTree(exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null).getBody());
        assertThat(started.get("state").asText()).isEqualTo("STAGED");
        String proposalId = started.get("proposalIds").get(0).asText();
        JsonNode listed = JSON.readTree(exchange(HttpMethod.GET, draft + "/ai-proposals", REVIEWER, null).getBody());
        assertThat(listed.get("proposals").get(0).get("status").asText()).isEqualTo("VERIFIER_FAILED");
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_AI_PROPOSED");

        // undecided: validation refuses it (plan decision 23)
        JsonNode undecided = JSON.readTree(exchange(HttpMethod.POST, draft + "/validate", REVIEWER, null).getBody());
        assertThat(undecided.get("outcome").asText()).isEqualTo("FAILED");
        assertThat(undecided.get("findings")).extracting(JsonNode::asText).containsExactly("PROPOSAL_UNDECIDED");
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_AI_PROPOSED");

        // a human cannot accept it, but can reject it while the draft is DRAFT_AI_PROPOSED
        assertProblem(exchange(HttpMethod.POST, draft + "/ai-proposals/" + proposalId + "/accept", REVIEWER, ACCEPT),
                409, "ILLEGAL_TRANSITION");
        ResponseEntity<String> rejected = exchange(HttpMethod.POST,
                draft + "/ai-proposals/" + proposalId + "/reject", REVIEWER, "{\"reason\": \"NOT_ENTAILED\"}");
        assertThat(rejected.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(rejected.getBody()).get("status").asText()).isEqualTo("REJECTED");

        assertThat(exchange(HttpMethod.POST, draft + "/validate", REVIEWER, null).getStatusCode().value()).isEqualTo(200);
        assertThat(exchange(HttpMethod.POST, draft + "/approve", SECOND_REVIEWER, null).getStatusCode().value())
                .isEqualTo(200);
        assertThat(exchange(HttpMethod.POST, draft + "/publish", PUBLISHER, null).getStatusCode().value()).isEqualTo(200);
        assertThat(SEEDS.state(draft)).isEqualTo("PUBLISHED");
        assertThat(acceptedRulesPublishedFor(draft)).isZero();
    }

    @Test
    @Tag("RGW-API-11")
    void RGWAPI11_anAcceptNeedsAKnownReasonWhichIsStoredAndShownInHistory() throws IOException {
        UUID draft = SEEDS.nistDraft().draftId();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.PASS);
        UUID proposalId = UUID.fromString(JSON.readTree(exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER,
                null).getBody()).get("proposalIds").get(0).asText());
        String accept = draft + "/ai-proposals/" + proposalId + "/accept";
        // text that is not JSON at all is refused earlier, by the shared malformed-json problem
        for (String body : Arrays.asList(null, "", "{}", "{\"reason\": null}", "{\"reason\": \"BECAUSE\"}",
                "{\"reason\": \"NOT_ENTAILED\"}", "{\"reason\": \"ENTAILED_AS_CITED\", \"note\": \"x\"}", "[]")) {
            assertProblem(exchange(HttpMethod.POST, accept, REVIEWER, body), 400, "INVALID_REQUEST");
        }
        assertThat(DB.admin().sql("SELECT count(*) FROM comply.review_decision WHERE proposal_id = :p")
                .param("p", proposalId).query(Long.class).single()).isZero();

        assertThat(exchange(HttpMethod.POST, accept, REVIEWER, "{\"reason\": \"VERIFIED_AGAINST_SOURCE\"}")
                .getStatusCode().value()).isEqualTo(200);
        assertThat(DB.admin().sql("SELECT reason FROM comply.review_decision WHERE proposal_id = :p")
                .param("p", proposalId).query(String.class).single()).isEqualTo("VERIFIED_AGAINST_SOURCE");
        JsonNode detail = JSON.readTree(exchange(HttpMethod.GET, draft + "/ai-proposals/" + proposalId, REVIEWER,
                null).getBody());
        assertThat(detail.get("history")).anySatisfy(d -> {
            assertThat(d.get("action").asText()).isEqualTo("ACCEPT_PROPOSAL");
            assertThat(d.get("reason").asText()).isEqualTo("VERIFIED_AGAINST_SOURCE");
        });
    }

    @Test
    @Tag("RGW-API-10")
    void RGWAPI10_aVerifierFailedRunIsStillProposedAndItsReplyMatchesTheOpenApiDocument() throws IOException {
        UUID draft = SEEDS.nistDraft().draftId();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.fail("NOT_ENTAILED", "nist:ac-1"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.fail("NOT_ENTAILED", "nist:ac-1"));
        JsonNode started = JSON.readTree(exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null).getBody());
        assertThat(AdminCatalogContractIT.schema(AdminCatalogContractIT.document(), "StartRunResponse")
                .validate(started)).isEmpty();
        assertThat(started.get("outcome").asText()).as("a verifier-failed proposal is still a proposal")
                .isEqualTo("PROPOSED");
    }

    @Test
    @Tag("FR-06")
    void FR06_aiProposalResponsesMatchTheOpenApiDocument() throws IOException {
        JsonNode document = AdminCatalogContractIT.document();
        UUID draft = SEEDS.nistDraft().draftId();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.fail("NOT_ENTAILED", "nist:ac-1"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.fail("NOT_ENTAILED", "nist:ac-1"));
        String started = exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null).getBody();
        String listed = exchange(HttpMethod.GET, draft + "/ai-proposals", REVIEWER, null).getBody();
        String proposalId = JSON.readTree(started).get("proposalIds").get(0).asText();
        String decided = exchange(HttpMethod.POST, draft + "/ai-proposals/" + proposalId + "/reject", REVIEWER,
                "{\"reason\": \"NOT_ENTAILED\"}").getBody();
        assertThat(AdminCatalogContractIT.schema(document, "StartRunResponse").validate(JSON.readTree(started))).isEmpty();
        assertThat(AdminCatalogContractIT.schema(document, "ProposalListResponse").validate(JSON.readTree(listed)))
                .isEmpty();
        assertThat(JSON.readTree(listed).get("proposals").get(0).get("status").asText()).isEqualTo("VERIFIER_FAILED");
        assertThat(AdminCatalogContractIT.schema(document, "ProposalDecisionResponse").validate(JSON.readTree(decided)))
                .isEmpty();
    }
}
