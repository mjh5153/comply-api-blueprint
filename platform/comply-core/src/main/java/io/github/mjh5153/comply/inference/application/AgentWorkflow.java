package io.github.mjh5153.comply.inference.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.AgentRecordRepository;
import io.github.mjh5153.comply.inference.application.port.AgentTelemetry;
import io.github.mjh5153.comply.inference.application.port.EvidenceReader;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.application.port.ProposalRepository;
import io.github.mjh5153.comply.inference.application.port.StageCodec;
import io.github.mjh5153.comply.inference.domain.AgentRunRecord;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.Boundary;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.inference.domain.ChangeImpact;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.InferenceRecord;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.inference.domain.ProposalStatusCode;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.inference.domain.RunBudget;
import io.github.mjh5153.comply.inference.domain.ImpactClass;
import io.github.mjh5153.comply.inference.domain.RunResult;
import io.github.mjh5153.comply.inference.domain.StageContract;
import io.github.mjh5153.comply.inference.domain.StageInput;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.inference.domain.VerifierFinding;
import io.github.mjh5153.comply.inference.domain.VerifierVerdict;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The fixed rule-proposal workflow (ADR-009): route, change impact, then for each target unit propose, verify and
 * at most one correction, then stage. Every exit is STAGED or FAILED_CLOSED.
 */
@Implements({"DOM-04", "ARCH-13", "ARCH-15", "ARCH-18", "NORM-11", "NORM-12", "NORM-14", "AGT-04", "AGT-06",
        "AGT-08", "AGT-12", "AGT-16", "AGT-17", "AGT-21", "AGT-23", "AGT-24", "INV-19", "INV-20", "OBS-26", "OBS-27",
        "DEC-THINKING-TOKENS"})
public final class AgentWorkflow {
    static final Map<String, Set<String>> ROUTES = Map.of(
            "oscal-catalog-json", Set.of("CONTROL", "CONTROL_ENHANCEMENT"),
            "ecfr-full-xml", Set.of("REQUIREMENT", "APPLICABILITY"));

    private final EvidenceReader evidence;
    private final AgentRecordRepository records;
    private final ModelGateway model;
    private final StageCodec codec;
    private final AgentTelemetry telemetry;
    private final List<FactDefinition> facts;
    private final String modelId;
    private final CostModel cost;
    private final RunBudget budget;
    private final Clock clock;
    private final SafeOutputGate gate;
    private final ToolGateway tools;

    public AgentWorkflow(EvidenceReader evidence, AgentRecordRepository records, ProposalRepository proposals,
            ModelGateway model, StageCodec codec, AgentTelemetry telemetry, Map<String, FactDefinition> facts,
            String modelId, CostModel cost, RunBudget budget, Clock clock) {
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.records = Objects.requireNonNull(records, "records");
        this.model = Objects.requireNonNull(model, "model");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.facts = facts.values().stream().sorted(Comparator.comparing(FactDefinition::factId)).toList();
        this.modelId = Objects.requireNonNull(modelId, "modelId");
        this.cost = Objects.requireNonNull(cost, "cost");
        this.budget = Objects.requireNonNull(budget, "budget");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.gate = new SafeOutputGate(codec, budget.maxUnits(), facts);
        this.tools = new ToolGateway(records, Objects.requireNonNull(proposals, "proposals"), telemetry, clock);
    }

    public RunResult start(UUID draftId) {
        DraftContext draft = evidence.load(draftId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        if (draft.state() != DraftState.DRAFT_PARSED) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
        AgentRunRecord run = new AgentRunRecord(UUID.randomUUID(), draftId, AgentRunRecord.AGENT_TYPE,
                AgentRunRecord.AGENT_VERSION, AgentRunRecord.TOOL_POLICY, RecordedInstant.now(clock));
        if (!records.start(run)) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return telemetry.observeRun(() -> new Run(new RunContext(run.agentRunId(), draft)).execute());
    }

    private static ContentHash hash(String text) {
        return ContentHash.of(text.getBytes(StandardCharsets.UTF_8));
    }

    /** One model call that returned; its inference record is written once the gate has judged the output. */
    private record Call(UUID inferenceId, AgentStage stage, String locator, ContentHash inputHash,
            ModelResponse response, long latencyMs, long costMicros) {
    }

    /** One run's mutable progress. Confined to the calling thread. */
    private final class Run {
        private final RunContext ctx;
        private final Instant started;
        private final List<StagedProposal> gated = new ArrayList<>();
        private AgentRunState state = AgentRunState.STARTED;
        private int units;
        private int calls;
        private int iterations;
        private long tokens;
        private long costMicros;
        private Map<ImpactClass, Integer> impactCounts = Map.of();

        Run(RunContext ctx) {
            this.ctx = ctx;
            this.started = clock.instant();
        }

        RunResult execute() {
            try {
                Set<String> kinds = ROUTES.get(ctx.draft().parserId());
                if (kinds == null) {
                    throw new FailClosed(FailReason.ROUTE_UNKNOWN);
                }
                List<EvidenceUnit> routed = ctx.draft().units().stream().filter(u -> kinds.contains(u.kind()))
                        .toList();
                Set<String> routedLocators = routed.stream().map(EvidenceUnit::locator).collect(Collectors.toSet());
                Map<String, String> published = new LinkedHashMap<>();
                for (EvidenceUnit u : routed) {
                    tools.readNormalizedRecord(ctx, u.locator());
                    tools.searchPublishedCatalog(ctx, u.locator()).ifPresent(b -> published.put(u.locator(), b));
                }
                Call impactCall = call(AgentStage.CHANGE_IMPACT, null, new StageInput.ImpactInput(routed, published));
                ChangeImpact impact = gated(impactCall, raw -> gate.impact(raw, routedLocators))
                        .withUnpublishedAsNew(published.keySet());
                impactCounts = impact.counts();
                move(AgentRunState.IMPACT_DONE);
                List<String> targets = impact.targets();
                units = targets.size();
                checkBudget(calls);
                for (String target : targets) {
                    proposeAndVerify(target);
                }
                return stageGated()
                        ? finish(AgentRunState.STAGED, null, stagedIds())
                        : finish(AgentRunState.FAILED_CLOSED, FailReason.TRANSITION_NOT_ALLOWED, List.of());
            } catch (FailClosed e) {
                try {
                    return failClosed(e.reason());
                } catch (RuntimeException | StackOverflowError unexpected) {
                    abandon(unexpected);
                    throw unexpected;
                }
            } catch (RuntimeException | StackOverflowError e) {
                // StackOverflowError is caught too (as in NormalizationService): deeply nested output must not
                // leave the run active. The codec bounds nesting depth, so this is a second line of defence.
                abandon(e);
                throw e;
            }
        }

        private void proposeAndVerify(String target) {
            EvidenceUnit unit = tools.readNormalizedRecord(ctx, target);
            List<EvidenceUnit> definitions = tools.readDefinedTerms(ctx, target);
            List<VerifierFinding> prior = List.of();
            List<UUID> inferenceIds = new ArrayList<>();
            int limit = StageContract.of(AgentStage.RULE_PROPOSAL).iterationLimit();
            for (int attempt = 1; ; attempt++) {
                iterations = Math.max(iterations, attempt);
                if (attempt == 1) {
                    move(AgentRunState.PROPOSED);
                }
                Call proposalCall = call(AgentStage.RULE_PROPOSAL, target,
                        new StageInput.ProposalInput(unit, definitions, facts, prior));
                inferenceIds.add(proposalCall.inferenceId());
                RuleProposal proposal = gated(proposalCall,
                        raw -> gate.proposal(raw, target, ctx.draft().locators(), gated.size()));
                Call verifierCall = call(AgentStage.VERIFIER, target,
                        new StageInput.VerifierInput(proposal.forVerifier(), unit, definitions));
                inferenceIds.add(verifierCall.inferenceId());
                VerifierVerdict verdict = gated(verifierCall, raw -> gate.verdict(raw, ctx.draft().locators()));
                move(AgentRunState.VERIFIED);
                if (verdict.passed() || attempt == limit) {
                    gated.add(staged(proposal, verdict, inferenceIds));
                    return;
                }
                prior = verdict.findings();
                move(AgentRunState.CORRECTING);
            }
        }

        /** Encodes the input, checks the call budget, calls the model and accounts for the result. */
        private Call call(AgentStage stage, String locator, StageInput input) {
            String inputJson = codec.encode(stage, input);
            ContentHash inputHash = hash(inputJson);
            checkBudget(calls + 1);
            UUID inferenceId = UUID.randomUUID();
            boundary(Boundary.MODEL_CALL_OUT, stage, inputHash, null, 0, 0, "sent", null);
            Instant before = clock.instant();
            ModelResponse response;
            try {
                response = model.invoke(new ModelRequest(stage.promptVersion(), modelId, inputJson,
                        StageContract.of(stage).maxOutputTokens()));
            } catch (ModelCallException e) {
                long latencyMs = Duration.between(before, clock.instant()).toMillis();
                calls++;
                records.inference(inference(inferenceId, stage, locator, inputHash, null,
                        InferenceRecord.Validation.NOT_RUN, e.reason(), 0, 0, latencyMs, 0));
                telemetry.modelCall(stage, false, Duration.ofMillis(latencyMs), 0, 0, 0);
                boundary(Boundary.MODEL_CALL_BACK, stage, inputHash, null, 0, 0, "failed", e.reason());
                throw new FailClosed(e.reason());
            }
            long latencyMs = Duration.between(before, clock.instant()).toMillis();
            int billableOutput = response.billableOutputTokens();
            long callCost = cost.costMicros(response.inputTokens(), billableOutput);
            calls++;
            tokens += (long) response.inputTokens() + billableOutput;
            costMicros += callCost;
            telemetry.modelCall(stage, true, Duration.ofMillis(latencyMs), response.inputTokens(),
                    billableOutput, callCost);
            boundary(Boundary.MODEL_CALL_BACK, stage, inputHash, null, response.inputTokens(),
                    billableOutput, "received", null);
            return new Call(inferenceId, stage, locator, inputHash, response, latencyMs, callCost);
        }

        /**
         * Runs the safe-output check, writes the call's inference record with the verdict, then checks the budget.
         * Only gate reasons reach the catch, so every failure written here is a valid inference_run failure code.
         */
        private <T> T gated(Call call, Function<String, T> check) {
            String raw = call.response().outputJson();
            ContentHash outputHash = raw == null ? null : hash(raw);
            T value;
            try {
                value = check.apply(raw);
            } catch (FailClosed f) {
                records.inference(inference(call, outputHash, InferenceRecord.Validation.INVALID, f.reason()));
                telemetry.structuredOutputFailure(call.stage());
                boundary(Boundary.SAFE_OUTPUT, call.stage(), call.inputHash(), outputHash, 0, 0, "refused",
                        f.reason());
                throw f;
            }
            records.inference(inference(call, outputHash, InferenceRecord.Validation.VALID, null));
            boundary(Boundary.SAFE_OUTPUT, call.stage(), call.inputHash(), outputHash, 0, 0, "passed", null);
            checkBudget(calls);
            return value;
        }

        private StagedProposal staged(RuleProposal proposal, VerifierVerdict verdict, List<UUID> inferenceIds) {
            String body = codec.encodeProposal(proposal);
            return new StagedProposal(UUID.randomUUID(), proposal.unitLocator(),
                    verdict.passed() ? ProposalStatusCode.AI_PROPOSED : ProposalStatusCode.VERIFIER_FAILED, body,
                    hash(body), verdict.findings(), List.copyOf(inferenceIds));
        }

        /** True when the gated proposals (possibly none) are staged; false when the draft moved underneath. */
        private boolean stageGated() {
            gate.staging(ctx.draft().state());
            boolean staged = tools.stageRuleProposals(ctx, gated);
            boundary(Boundary.STAGING, null, null, null, 0, 0, staged ? "staged" : "refused",
                    staged ? null : FailReason.TRANSITION_NOT_ALLOWED);
            return staged;
        }

        /** Decision 4: proposals that already passed the gate are still staged when the run fails closed. */
        private RunResult failClosed(FailReason reason) {
            List<UUID> stagedIds = List.of();
            if (!gated.isEmpty()) {
                try {
                    if (stageGated()) {
                        stagedIds = stagedIds();
                    }
                } catch (FailClosed ignored) {
                    // The run is already failing; the original reason is the one recorded.
                }
            }
            return finish(AgentRunState.FAILED_CLOSED, reason, stagedIds);
        }

        /**
         * An unexpected error (a database failure, say) must not leave the run active and block the draft. If even
         * this write fails, the original error propagates with the write failure attached as suppressed, and the run
         * stays active: an operator fails it closed by hand (runbook "Stale active run").
         */
        private void abandon(Throwable original) {
            try {
                finish(AgentRunState.FAILED_CLOSED, FailReason.ABANDONED, List.of());
            } catch (RuntimeException suppressed) {
                original.addSuppressed(suppressed);
            }
        }

        /**
         * The next state is assigned only after the run record is written, so a failed write leaves the run
         * non-terminal in memory and {@link #abandon} can still record FAILED_CLOSED/ABANDONED.
         */
        private RunResult finish(AgentRunState end, FailReason reason, List<UUID> stagedIds) {
            AgentRunState next = state.moveTo(end);
            boolean withinBudget = reason == null || !reason.name().startsWith("BUDGET_");
            records.finish(ctx.agentRunId(), next, reason, iterations, withinBudget, RecordedInstant.now(clock));
            state = next;
            RunResult result = new RunResult(ctx.agentRunId(), next, reason, stagedIds, impactCounts);
            telemetry.runEnded(result.outcome(), reason);
            return result;
        }

        private List<UUID> stagedIds() {
            return gated.stream().map(StagedProposal::proposalId).toList();
        }

        private void move(AgentRunState next) {
            state = state.moveTo(next);
            records.advance(ctx.agentRunId(), state, iterations);
        }

        private void checkBudget(int callCount) {
            Optional<FailReason> exceeded = budget.exceeded(units, callCount, tokens,
                    Duration.between(started, clock.instant()), costMicros);
            if (exceeded.isPresent()) {
                throw new FailClosed(exceeded.get());
            }
        }

        private InferenceRecord inference(Call c, ContentHash outputHash, InferenceRecord.Validation validation,
                FailReason failure) {
            return inference(c.inferenceId(), c.stage(), c.locator(), c.inputHash(), outputHash, validation, failure,
                    c.response().inputTokens(), c.response().billableOutputTokens(), c.latencyMs(), c.costMicros());
        }

        private InferenceRecord inference(UUID id, AgentStage stage, String locator, ContentHash inputHash,
                ContentHash outputHash, InferenceRecord.Validation validation, FailReason failure, int inputTokens,
                int outputTokens, long latencyMs, long callCost) {
            return new InferenceRecord(id, ctx.agentRunId(), stage, locator, modelId, stage.promptVersion(),
                    inputHash, outputHash, StageContract.of(stage).outputSchema(), validation, failure, inputTokens,
                    outputTokens, latencyMs, callCost, RecordedInstant.now(clock));
        }

        private void boundary(Boundary boundary, AgentStage stage, ContentHash inputHash, ContentHash outputHash,
                int inputTokens, int outputTokens, String outcome, FailReason reason) {
            telemetry.boundary(new BoundaryEvent(boundary, ctx.agentRunId(), ctx.draft().draftId(), stage, null,
                    inputHash, outputHash, inputTokens, outputTokens, outcome, reason));
        }
    }
}
