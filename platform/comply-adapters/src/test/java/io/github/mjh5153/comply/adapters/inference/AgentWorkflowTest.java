package io.github.mjh5153.comply.adapters.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.AgentWorkflow;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.Boundary;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.InferenceRecord;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.PolicyDecision;
import io.github.mjh5153.comply.inference.domain.ProposalStatusCode;
import io.github.mjh5153.comply.inference.domain.RunBudget;
import io.github.mjh5153.comply.inference.domain.ImpactClass;
import io.github.mjh5153.comply.inference.domain.RunOutcome;
import io.github.mjh5153.comply.inference.domain.RunResult;
import io.github.mjh5153.comply.inference.domain.StageContract;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.inference.domain.ToolName;
import io.github.mjh5153.comply.inference.domain.VerifierCode;
import io.github.mjh5153.comply.inference.domain.VerifierFinding;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DOM-04", "ARCH-13", "ARCH-15", "ARCH-18", "NORM-11", "NORM-12", "NORM-14", "AGT-04", "AGT-06",
        "AGT-08", "AGT-12", "AGT-16", "AGT-17", "AGT-18", "AGT-21", "AGT-23", "AGT-24", "INV-19", "INV-20", "OBS-26",
        "DEC-THINKING-TOKENS", "RGW-API-10"})
class AgentWorkflowTest {
    final AgentFakes.Evidence evidence = new AgentFakes.Evidence();
    final AgentFakes.Records records = new AgentFakes.Records();
    final AgentFakes.Proposals proposals = new AgentFakes.Proposals();
    final AgentFakes.Telemetry telemetry = new AgentFakes.Telemetry();
    final AgentFakes.ScriptedModel model = new AgentFakes.ScriptedModel();
    final AgentFakes.MutableClock clock = new AgentFakes.MutableClock();

    AgentWorkflow workflow(RunBudget budget) {
        model.clock = clock;
        return new AgentWorkflow(evidence, records, proposals, model, new JacksonStageCodec(), telemetry,
                AgentFakes.FACTS, "model-x", new CostModel(300, 2500), budget, clock);
    }

    AgentWorkflow workflow() {
        return workflow(RunBudget.DEFAULT);
    }

    /** Both requirements are targets; both proposals pass verification. Five calls. */
    void scriptHappyPath() {
        model.answer(AgentStage.CHANGE_IMPACT,
                        AgentFakes.impact("ecfr:45/164.104", "NEW", "ecfr:45/164.105", "SUBSTANTIVE"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS)
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.105"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS);
    }

    @Test
    @Tag("ARCH-13")
    void ARCH13_stagesRunInTheFixedOrder() {
        scriptHappyPath();
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.STAGED);
        assertThat(model.requests).extracting(ModelRequest::promptVersion).containsExactly("change-impact.v3",
                "rule-proposal.v2", "verifier.v2", "rule-proposal.v2", "verifier.v2");
        assertThat(records.states).containsExactly(AgentRunState.STARTED, AgentRunState.IMPACT_DONE,
                AgentRunState.PROPOSED, AgentRunState.VERIFIED, AgentRunState.PROPOSED, AgentRunState.VERIFIED,
                AgentRunState.STAGED);
        records.active = true;
        assertThatThrownBy(() -> workflow().start(AgentFakes.DRAFT)).isInstanceOf(ReviewException.class)
                .extracting("code").isEqualTo(ReviewErrorCode.CONCURRENT_UPDATE);
    }

    @Test
    @Tag("DOM-04")
    @Tag("ARCH-18")
    void DOM04_ARCH18_aRunOnlyStagesProposalsAndNeverMovesBeyondDraftAiProposed() {
        scriptHappyPath();
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(proposals.draftState).isEqualTo(DraftState.DRAFT_AI_PROPOSED);
        assertThat(proposals.staged).extracting(StagedProposal::status).containsOnly(ProposalStatusCode.AI_PROPOSED);
        assertThat(result.proposalIds())
                .containsExactlyElementsOf(proposals.staged.stream().map(StagedProposal::proposalId).toList());
        assertThat(ProposalStatusCode.values())
                .containsExactly(ProposalStatusCode.AI_PROPOSED, ProposalStatusCode.VERIFIER_FAILED);
        evidence.context = new DraftContext(AgentFakes.DRAFT, AgentFakes.RUN, "ecfr-full-xml",
                DraftState.DRAFT_AI_PROPOSED, 4, AgentFakes.hipaaDraft().units(), Map.of());
        assertThatThrownBy(() -> workflow().start(AgentFakes.DRAFT)).isInstanceOf(ReviewException.class)
                .extracting("code").isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION);
    }

    @Test
    @Tag("NORM-11")
    void NORM11_theModelReceivesOnlyNormalizedExcerptsInsideTheEnvelope() {
        scriptHappyPath();
        workflow().start(AgentFakes.DRAFT);
        assertThat(model.requests).extracting(ModelRequest::modelId).containsOnly("model-x");
        assertThat(model.requests).allSatisfy(r -> assertThat(r.inputJson()).doesNotContain("ecfr:45/164.106")
                .doesNotContain("Editorial note"));
        assertThat(model.requests.get(0).inputJson()).contains("\"schemaVersion\":\"impact-input/1\"");
        assertThat(model.requests.get(1).inputJson()).contains("\"schemaVersion\":\"proposal-input/1\"")
                .contains("ecfr:45/164.104").contains("ecfr:45/160.103").doesNotContain("ecfr:45/164.105");
        assertThat(model.requests.get(2).inputJson()).contains("\"schemaVersion\":\"verifier-input/1\"");
    }

    @Test
    @Tag("NORM-12")
    @Tag("NORM-14")
    void NORM12_NORM14_stagingMovesTheDraftToDraftAiProposed() {
        scriptHappyPath();
        workflow().start(AgentFakes.DRAFT);
        assertThat(proposals.draftState).isEqualTo(DraftState.DRAFT_AI_PROPOSED);
        assertThat(records.tools).last().extracting(ToolInvocation::tool).isEqualTo(ToolName.STAGE_RULE_PROPOSAL);
        assertThat(telemetry.boundaries).extracting(BoundaryEvent::boundary).contains(Boundary.STAGING);
    }

    @Test
    @Tag("AGT-04")
    @Tag("AGT-17")
    void AGT04_AGT17_theVerifierIsASeparateCallThatSeesOnlyTheStructuredProposal() {
        scriptHappyPath();
        workflow().start(AgentFakes.DRAFT);
        ModelRequest verifier = model.requests.get(2);
        assertThat(verifier.promptVersion()).isEqualTo("verifier.v2");
        assertThat(verifier.inputJson()).contains("\"predicate\"").contains("hipaa.covered_entity")
                .doesNotContain("ambiguities").doesNotContain("scope unclear").doesNotContain("confidence");
    }

    @Test
    @Tag("ARCH-15")
    @Tag("AGT-06")
    void ARCH15_AGT06_oneCorrectionThenVerifierFailed() {
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/164.104", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.fail("LOGIC_ERROR", "ecfr:45/164.104"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.fail("MISSING_CONDITION", "ecfr:45/164.104"));
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.STAGED);
        assertThat(model.requests).hasSize(5);
        assertThat(model.requests.get(3).inputJson()).contains("LOGIC_ERROR");
        assertThat(records.states).containsSubsequence(AgentRunState.VERIFIED, AgentRunState.CORRECTING,
                AgentRunState.VERIFIED, AgentRunState.STAGED);
        assertThat(proposals.staged).singleElement().satisfies(p -> {
            assertThat(p.status()).isEqualTo(ProposalStatusCode.VERIFIER_FAILED);
            assertThat(p.findings()).extracting(VerifierFinding::code).containsExactly(VerifierCode.MISSING_CONDITION);
            assertThat(p.inferenceIds()).hasSize(4);
        });
        assertThat(records.finalIterations).isEqualTo(2);
    }

    @Test
    @Tag("AGT-08")
    void AGT08_routingFollowsTheParserAndAnUnknownRouteFailsClosed() {
        scriptHappyPath();
        workflow().start(AgentFakes.DRAFT);
        assertThat(model.requests.get(0).inputJson()).contains("ecfr:45/164.104").contains("ecfr:45/164.105")
                .doesNotContain("ecfr:45/160.103").doesNotContain("ecfr:45/164.106");

        model.answers.clear();
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/160.103", "NEW"));
        assertThat(workflow().start(AgentFakes.DRAFT).reason()).isEqualTo(FailReason.CITATION_UNKNOWN);

        model.requests.clear();
        evidence.context = AgentFakes.withParser(AgentFakes.hipaaDraft(), "unknown-parser");
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(result.reason()).isEqualTo(FailReason.ROUTE_UNKNOWN);
        assertThat(model.requests).isEmpty();
    }

    @Test
    @Tag("AGT-12")
    void AGT12_onlySubstantiveAndNewUnitsAreProposed() {
        // Both units are already published, so the model's EDITORIAL and UNCHANGED stand.
        evidence.context = new DraftContext(AgentFakes.DRAFT, AgentFakes.RUN, "ecfr-full-xml", DraftState.DRAFT_PARSED,
                3, AgentFakes.hipaaDraft().units(),
                Map.of("ecfr:45/164.104", "{\"text\":\"old\"}", "ecfr:45/164.105", "{\"text\":\"old\"}"));
        model.answer(AgentStage.CHANGE_IMPACT,
                AgentFakes.impact("ecfr:45/164.104", "EDITORIAL", "ecfr:45/164.105", "UNCHANGED"));
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.STAGED);
        assertThat(result.proposalIds()).isEmpty();
        assertThat(model.requests).hasSize(1);
        assertThat(proposals.draftState).isEqualTo(DraftState.DRAFT_PARSED);

        model.answer(AgentStage.CHANGE_IMPACT,
                        AgentFakes.impact("ecfr:45/164.104", "EDITORIAL", "ecfr:45/164.105", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.105"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS);
        workflow().start(AgentFakes.DRAFT);
        assertThat(proposals.staged).extracting(StagedProposal::unitLocator).containsExactly("ecfr:45/164.105");
    }

    @Test
    @Tag("AGT-12")
    void AGT12_aUnitWithNoPublishedBodyIsNewWhateverTheModelSays() {
        // RGW-5 attempt 4: a live model called a never-published unit UNCHANGED, so nothing was proposed.
        evidence.context = new DraftContext(AgentFakes.DRAFT, AgentFakes.RUN, "ecfr-full-xml", DraftState.DRAFT_PARSED,
                3, AgentFakes.hipaaDraft().units(), Map.of("ecfr:45/164.104", "{\"text\":\"old\"}"));
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/164.105", "UNCHANGED"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.105"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS);
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.STAGED);
        assertThat(proposals.staged).extracting(StagedProposal::unitLocator).containsExactly("ecfr:45/164.105");
    }

    @Test
    @Tag("AGT-16")
    @Tag("AGT-18")
    void AGT16_AGT18_verifierFindingsAreStoredWithTheirCodes() {
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/164.104", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.fail("CITATION_WRONG", "ecfr:45/164.104"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.fail("OVERGENERALIZED", "ecfr:45/164.104"));
        workflow().start(AgentFakes.DRAFT);
        StagedProposal staged = proposals.staged.get(0);
        assertThat(staged.findings()).containsExactly(new VerifierFinding(VerifierCode.OVERGENERALIZED,
                "ecfr:45/164.104"));
        assertThat(staged.bodyJson()).contains("hipaa.covered_entity").doesNotContain("OVERGENERALIZED");
        assertThat(staged.bodyHash()).isEqualTo(ContentHash.of(staged.bodyJson().getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @Tag("AGT-21")
    @Tag("OBS-26")
    void AGT21_OBS26_runsInferencesAndToolCallsAreDurableRecords() {
        scriptHappyPath();
        workflow().start(AgentFakes.DRAFT);
        assertThat(records.runs).singleElement().satisfies(r -> {
            assertThat(r.agentType()).isEqualTo("RULE_PROPOSAL_WORKFLOW");
            assertThat(r.agentVersion()).isEqualTo(1);
            assertThat(r.toolPolicyVersion()).isEqualTo("tool-policy/1");
        });
        assertThat(records.inferences).hasSize(5).allSatisfy(i -> {
            assertThat(i.inputHash().value()).startsWith("sha256:");
            assertThat(i.outputHash()).isNotNull();
            assertThat(i.validation()).isEqualTo(InferenceRecord.Validation.VALID);
            assertThat(i.inputTokens()).isEqualTo(100);
            assertThat(i.outputTokens()).isEqualTo(50);
            assertThat(i.costMicros()).isEqualTo((100 * 300 + 50 * 2500) / 1000);
        });
        assertThat(records.inferences).extracting(InferenceRecord::stage).containsExactly(AgentStage.CHANGE_IMPACT,
                AgentStage.RULE_PROPOSAL, AgentStage.VERIFIER, AgentStage.RULE_PROPOSAL, AgentStage.VERIFIER);
        assertThat(proposals.staged.get(0).inferenceIds()).hasSize(2)
                .isSubsetOf(records.inferences.stream().map(InferenceRecord::inferenceId).toList());
        assertThat(records.tools).isNotEmpty().extracting(ToolInvocation::decision)
                .containsOnly(PolicyDecision.ALLOWED);
        assertThat(records.withinBudget).isTrue();
        assertThat(telemetry.calls).hasSize(5);
    }

    @Test
    @Tag("AGT-24")
    @Tag("INV-20")
    void AGT24_INV20_invalidOutputFailsClosedAndKeepsGatedProposals() {
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/164.104", "NEW", "ecfr:45/164.105", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS)
                .answer(AgentStage.RULE_PROPOSAL, "{\"not\":\"a proposal\"}");
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(result.reason()).isEqualTo(FailReason.SCHEMA_INVALID);
        assertThat(proposals.staged).extracting(StagedProposal::unitLocator).containsExactly("ecfr:45/164.104");
        assertThat(result.proposalIds()).hasSize(1);
        assertThat(records.inferences).last().satisfies(i -> {
            assertThat(i.validation()).isEqualTo(InferenceRecord.Validation.INVALID);
            assertThat(i.failure()).isEqualTo(FailReason.SCHEMA_INVALID);
        });
        assertThat(telemetry.outputFailures).containsExactly(AgentStage.RULE_PROPOSAL);
        assertThat(records.finalReason).isEqualTo(FailReason.SCHEMA_INVALID);
    }

    @Test
    @Tag("INV-20")
    @Tag("AGT-21")
    void INV20_AGT21_aFailedFinishWriteStillRecordsTheRunAbandoned() {
        scriptHappyPath();
        IllegalStateException storage = new IllegalStateException("finish write failed");
        records.finishFailure = storage;
        assertThatThrownBy(() -> workflow().start(AgentFakes.DRAFT)).isSameAs(storage);
        assertThat(records.active).isFalse();
        assertThat(records.finalReason).isEqualTo(FailReason.ABANDONED);
        assertThat(records.states).last().isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(storage.getSuppressed()).isEmpty();
        scriptHappyPath();
        assertThat(workflow().start(AgentFakes.DRAFT).state()).isEqualTo(AgentRunState.STAGED);
    }

    @Test
    @Tag("INV-20")
    void INV20_aFailClosedFromStagingIsRecordedAsTheRunsFailReason() {
        scriptHappyPath();
        proposals.stageFailure = new FailClosed(FailReason.TRANSITION_NOT_ALLOWED);
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(result.reason()).isEqualTo(FailReason.TRANSITION_NOT_ALLOWED);
        assertThat(result.proposalIds()).isEmpty();
        assertThat(records.finalReason).isEqualTo(FailReason.TRANSITION_NOT_ALLOWED);
        assertThat(records.active).isFalse();
        assertThat(proposals.staged).isEmpty();
    }

    @Test
    @Tag("INV-20")
    void INV20_inAFailingRunAFailClosedFromStagingKeepsTheOriginalReason() {
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/164.104", "NEW", "ecfr:45/164.105", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS)
                .answer(AgentStage.RULE_PROPOSAL, "{\"not\":\"a proposal\"}");
        proposals.stageFailure = new FailClosed(FailReason.TRANSITION_NOT_ALLOWED);
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(result.reason()).isEqualTo(FailReason.SCHEMA_INVALID);
        assertThat(result.proposalIds()).isEmpty();
        assertThat(records.finalReason).isEqualTo(FailReason.SCHEMA_INVALID);
        assertThat(records.active).isFalse();
        assertThat(proposals.staged).isEmpty();
    }

    @Test
    @Tag("INV-20")
    void INV20_anUnexpectedStagingErrorInAFailingRunIsAbandonedAndRethrown() {
        model.answer(AgentStage.CHANGE_IMPACT, AgentFakes.impact("ecfr:45/164.104", "NEW", "ecfr:45/164.105", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, AgentFakes.proposal("ecfr:45/164.104"))
                .answer(AgentStage.VERIFIER, AgentFakes.PASS)
                .answer(AgentStage.RULE_PROPOSAL, "{\"not\":\"a proposal\"}");
        IllegalStateException storage = new IllegalStateException("staging write failed");
        proposals.stageFailure = storage;
        assertThatThrownBy(() -> workflow().start(AgentFakes.DRAFT)).isSameAs(storage);
        assertThat(records.finalReason).isEqualTo(FailReason.ABANDONED);
        assertThat(records.states).last().isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(records.active).isFalse();
        assertThat(proposals.staged).isEmpty();
    }

    @Test
    @Tag("INV-20")
    void INV20_modelErrorsAndTimeoutsFailClosed() {
        model.answer(AgentStage.CHANGE_IMPACT, new ModelCallException(ModelCallException.Kind.TIMEOUT));
        assertThat(workflow().start(AgentFakes.DRAFT).reason()).isEqualTo(FailReason.MODEL_TIMEOUT);
        assertThat(records.inferences).singleElement().satisfies(i -> {
            assertThat(i.failure()).isEqualTo(FailReason.MODEL_TIMEOUT);
            assertThat(i.validation()).isEqualTo(InferenceRecord.Validation.NOT_RUN);
            assertThat(i.outputHash()).isNull();
        });
        for (ModelCallException.Kind kind : List.of(ModelCallException.Kind.RATE_LIMITED,
                ModelCallException.Kind.UNAVAILABLE, ModelCallException.Kind.INVALID_RESPONSE,
                ModelCallException.Kind.OVERSIZE)) {
            model.answer(AgentStage.CHANGE_IMPACT, new ModelCallException(kind));
            assertThat(workflow().start(AgentFakes.DRAFT).reason()).as(kind.name()).isEqualTo(FailReason.MODEL_ERROR);
        }
        assertThat(proposals.staged).isEmpty();
        assertThat(proposals.draftState).isEqualTo(DraftState.DRAFT_PARSED);
    }

    @Test
    @Tag("INV-19")
    @Tag("AGT-23")
    void INV19_AGT23_everyBudgetLimitEndsTheRunWithItsReason() {
        Map<FailReason, RunBudget> cases = new LinkedHashMap<>();
        cases.put(FailReason.BUDGET_UNITS, new RunBudget(1, 80, 400_000, Duration.ofSeconds(120), 2_000_000));
        cases.put(FailReason.BUDGET_CALLS, new RunBudget(25, 2, 400_000, Duration.ofSeconds(120), 2_000_000));
        cases.put(FailReason.BUDGET_TOKENS, new RunBudget(25, 80, 200, Duration.ofSeconds(120), 2_000_000));
        cases.put(FailReason.BUDGET_TIME, new RunBudget(25, 80, 400_000, Duration.ofSeconds(5), 2_000_000));
        cases.put(FailReason.BUDGET_COST, new RunBudget(25, 80, 400_000, Duration.ofSeconds(120), 200));
        cases.forEach((reason, budget) -> {
            model.answers.clear();
            model.perCall = reason == FailReason.BUDGET_TIME ? Duration.ofSeconds(6) : Duration.ZERO;
            scriptHappyPath();
            RunResult result = workflow(budget).start(AgentFakes.DRAFT);
            assertThat(result.state()).as(reason.name()).isEqualTo(AgentRunState.FAILED_CLOSED);
            assertThat(result.reason()).as(reason.name()).isEqualTo(reason);
            assertThat(records.withinBudget).as(reason.name()).isFalse();
        });
        assertThat(StageContract.of(AgentStage.RULE_PROPOSAL).iterationLimit()).isEqualTo(2);
    }

    @Test
    @Tag("DEC-THINKING-TOKENS")
    void DECTHINKINGTOKENS_budgetAndCostCountThinking() {
        model.thinking = 1000;
        scriptHappyPath();
        RunResult overBudget = workflow(new RunBudget(25, 80, 1100, Duration.ofSeconds(120), 2_000_000))
                .start(AgentFakes.DRAFT);
        assertThat(overBudget.state()).isEqualTo(AgentRunState.FAILED_CLOSED);
        assertThat(overBudget.reason()).isEqualTo(FailReason.BUDGET_TOKENS);
        assertThat(records.withinBudget).isFalse();

        model.answers.clear();
        records.inferences.clear();
        scriptHappyPath();
        RunResult result = workflow().start(AgentFakes.DRAFT);
        assertThat(result.state()).isEqualTo(AgentRunState.STAGED);
        assertThat(records.inferences).hasSize(5).allSatisfy(i -> {
            assertThat(i.inputTokens()).isEqualTo(100);
            assertThat(i.outputTokens()).isEqualTo(1050);
            assertThat(i.costMicros()).isEqualTo(new CostModel(300, 2500).costMicros(100, 1050));
        });
    }

    @Test
    @Tag("RGW-API-10")
    void RGWAPI10_aStagedRunWithNoProposalsIsNoProposalsWithItsImpactCounts() {
        evidence.context = new DraftContext(AgentFakes.DRAFT, AgentFakes.RUN, "ecfr-full-xml", DraftState.DRAFT_PARSED,
                3, AgentFakes.hipaaDraft().units(),
                Map.of("ecfr:45/164.104", "{\"text\":\"old\"}", "ecfr:45/164.105", "{\"text\":\"old\"}"));
        model.answer(AgentStage.CHANGE_IMPACT,
                AgentFakes.impact("ecfr:45/164.104", "EDITORIAL", "ecfr:45/164.105", "UNCHANGED"));

        RunResult result = workflow().start(AgentFakes.DRAFT);

        assertThat(result.state()).isEqualTo(AgentRunState.STAGED);
        assertThat(result.outcome()).isEqualTo(RunOutcome.NO_PROPOSALS);
        assertThat(result.impactCounts()).containsExactly(Map.entry(ImpactClass.NEW, 0),
                Map.entry(ImpactClass.SUBSTANTIVE, 0), Map.entry(ImpactClass.EDITORIAL, 1),
                Map.entry(ImpactClass.UNCHANGED, 1));
        assertThat(telemetry.outcomes).containsExactly(RunOutcome.NO_PROPOSALS);
    }

    @Test
    @Tag("RGW-API-10")
    void RGWAPI10_aRunWithAProposalIsProposedAndAFailedRunIsFailedClosedWithZeroCounts() {
        scriptHappyPath();
        RunResult proposed = workflow().start(AgentFakes.DRAFT);
        assertThat(proposed.outcome()).isEqualTo(RunOutcome.PROPOSED);
        // Neither unit is published, so both count as NEW whatever the model said (counts follow the override).
        assertThat(proposed.impactCounts()).containsEntry(ImpactClass.NEW, 2).containsEntry(ImpactClass.SUBSTANTIVE, 0);

        model.answer(AgentStage.CHANGE_IMPACT, new ModelCallException(ModelCallException.Kind.UNAVAILABLE));
        RunResult failed = workflow().start(AgentFakes.DRAFT);
        assertThat(failed.outcome()).isEqualTo(RunOutcome.FAILED_CLOSED);
        assertThat(failed.impactCounts()).containsOnlyKeys(ImpactClass.values()).allSatisfy((k, n) -> assertThat(n)
                .isZero());
        assertThat(telemetry.outcomes).containsExactly(RunOutcome.PROPOSED, RunOutcome.FAILED_CLOSED);
    }
}
