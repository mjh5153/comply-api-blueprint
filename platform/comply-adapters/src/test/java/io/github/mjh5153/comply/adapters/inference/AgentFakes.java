package io.github.mjh5153.comply.adapters.inference;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.AgentRecordRepository;
import io.github.mjh5153.comply.inference.application.port.AgentTelemetry;
import io.github.mjh5153.comply.inference.application.port.EvidenceReader;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.application.port.ProposalRepository;
import io.github.mjh5153.comply.inference.domain.AgentRunRecord;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.InferenceRecord;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.inference.domain.RunOutcome;
import io.github.mjh5153.comply.inference.domain.RunResult;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactType;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.Supplier;

/** Fakes for every inference port, plus a model scripted per prompt version. */
@Implements({"AGT-21", "OBS-26"})
final class AgentFakes {
    static final Instant T0 = Instant.parse("2026-11-26T00:00:00Z");
    static final UUID DRAFT = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    static final UUID RUN = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    static final Map<String, FactDefinition> FACTS = Map.of(
            "hipaa.covered_entity", new FactDefinition("hipaa.covered_entity", FactType.BOOLEAN, List.of(), 1, true),
            "hipaa.workforce_size", new FactDefinition("hipaa.workforce_size", FactType.NUMBER, List.of(), 1, true));

    private AgentFakes() {
    }

    static EvidenceUnit unit(String locator, String kind, String text) {
        return new EvidenceUnit(locator, null, kind, "{\"text\":\"" + text + "\"}");
    }

    /** An eCFR draft: two requirements (routed), one definition and one note (not routed). */
    static DraftContext hipaaDraft() {
        return new DraftContext(DRAFT, RUN, "ecfr-full-xml", DraftState.DRAFT_PARSED, 3, List.of(
                unit("ecfr:45/164.104", "REQUIREMENT", "Applicability to covered entities."),
                unit("ecfr:45/164.105", "REQUIREMENT", "Organizational requirements."),
                unit("ecfr:45/160.103", "DEFINITION", "Covered entity means a health plan."),
                unit("ecfr:45/164.106", "NOTE", "Editorial note.")), Map.of());
    }

    static DraftContext withParser(DraftContext d, String parserId) {
        return new DraftContext(d.draftId(), d.runId(), parserId, d.state(), d.version(), d.units(),
                d.publishedBodies());
    }

    static final class MutableClock extends Clock {
        Instant now = T0;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final class Evidence implements EvidenceReader {
        DraftContext context = hipaaDraft();

        @Override
        public Optional<DraftContext> load(UUID draftId) {
            return context.draftId().equals(draftId) ? Optional.of(context) : Optional.empty();
        }
    }

    static final class Records implements AgentRecordRepository {
        boolean active;
        final List<AgentRunRecord> runs = new ArrayList<>();
        final List<AgentRunState> states = new ArrayList<>();
        final List<InferenceRecord> inferences = new ArrayList<>();
        final List<ToolInvocation> tools = new ArrayList<>();
        FailReason finalReason;
        Boolean withinBudget;
        int finalIterations;
        /** When set, the next finish write throws it (once) and records nothing, like a failed database write. */
        RuntimeException finishFailure;

        @Override
        public boolean start(AgentRunRecord run) {
            if (active) {
                return false;
            }
            active = true;
            runs.add(run);
            states.add(AgentRunState.STARTED);
            return true;
        }

        @Override
        public void advance(UUID agentRunId, AgentRunState state, int iterations) {
            states.add(state);
        }

        @Override
        public void finish(UUID agentRunId, AgentRunState state, FailReason reason, int iterations,
                boolean withinBudget, RecordedInstant endedAt) {
            if (finishFailure != null) {
                RuntimeException failure = finishFailure;
                finishFailure = null;
                throw failure;
            }
            active = false;
            states.add(state);
            finalReason = reason;
            finalIterations = iterations;
            this.withinBudget = withinBudget;
        }

        @Override
        public void inference(InferenceRecord record) {
            inferences.add(record);
        }

        @Override
        public void tool(ToolInvocation invocation) {
            tools.add(invocation);
        }
    }

    static final class Proposals implements ProposalRepository {
        boolean draftMoved;
        /** When set, every stageAll call throws it and stages nothing. */
        RuntimeException stageFailure;
        DraftState draftState = DraftState.DRAFT_PARSED;
        final List<StagedProposal> staged = new ArrayList<>();

        @Override
        public boolean stageAll(UUID draftId, long expectedVersion, UUID agentRunId, List<StagedProposal> proposals,
                RecordedInstant stagedAt) {
            if (stageFailure != null) {
                throw stageFailure;
            }
            if (draftMoved) {
                return false;
            }
            staged.addAll(proposals);
            draftState = DraftState.DRAFT_AI_PROPOSED;
            return true;
        }
    }

    static final class Telemetry implements AgentTelemetry {
        final List<BoundaryEvent> boundaries = new ArrayList<>();
        final List<AgentStage> calls = new ArrayList<>();
        final List<AgentStage> outputFailures = new ArrayList<>();
        final List<RunOutcome> outcomes = new ArrayList<>();

        @Override
        public RunResult observeRun(Supplier<RunResult> run) {
            return run.get();
        }

        @Override
        public void modelCall(AgentStage stage, boolean succeeded, Duration latency, int inputTokens,
                int outputTokens, long costMicros) {
            calls.add(stage);
        }

        @Override
        public void structuredOutputFailure(AgentStage stage) {
            outputFailures.add(stage);
        }

        @Override
        public void runEnded(RunOutcome outcome, FailReason reason) {
            outcomes.add(outcome);
        }

        @Override
        public void boundary(BoundaryEvent event) {
            boundaries.add(event);
        }
    }

    /**
     * Answers each call from a queue per prompt version and records every request. An answer is either the output
     * JSON or a ModelCallException to throw. Each answer reports 100 input and 50 output tokens.
     */
    static final class ScriptedModel implements ModelGateway {
        final Map<String, Deque<Object>> answers = new HashMap<>();
        final List<ModelRequest> requests = new ArrayList<>();
        MutableClock clock;
        Duration perCall = Duration.ZERO;
        int thinking = 0;

        ScriptedModel answer(AgentStage stage, Object jsonOrException) {
            answers.computeIfAbsent(stage.promptVersion(), k -> new ArrayDeque<>()).add(jsonOrException);
            return this;
        }

        @Override
        public ModelResponse invoke(ModelRequest request) {
            requests.add(request);
            if (clock != null) {
                clock.now = clock.now.plus(perCall);
            }
            Object next = answers.get(request.promptVersion()).remove();
            if (next instanceof RuntimeException e) {
                throw e;
            }
            return new ModelResponse((String) next, 100, 50, thinking);
        }
    }

    /** change-impact/1 output from (locator, impact) pairs. */
    static String impact(String... locatorAndImpact) {
        StringJoiner units = new StringJoiner(",");
        for (int i = 0; i < locatorAndImpact.length; i += 2) {
            units.add("{\"locator\":\"" + locatorAndImpact[i] + "\",\"impact\":\"" + locatorAndImpact[i + 1] + "\"}");
        }
        return "{\"schemaVersion\":\"change-impact/1\",\"units\":[" + units + "]}";
    }

    static String proposal(String locator) {
        return proposal(locator, "stage_rule_proposal", locator);
    }

    static String proposal(String locator, String operation, String supporting) {
        return "{\"schemaVersion\":\"rule-proposal/1\",\"operation\":\"" + operation + "\",\"unitLocator\":\""
                + locator + "\",\"predicate\":{\"schemaVersion\":\"predicate/1\",\"root\":{\"op\":\"fact.equals\","
                + "\"fact\":\"hipaa.covered_entity\",\"value\":true}},\"requiredFacts\":[\"hipaa.covered_entity\"],"
                + "\"ambiguities\":[\"scope unclear\"],\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"HIGH\"},"
                + "\"supportingLocators\":[\"" + supporting + "\"]}";
    }

    static final String PASS = "{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"PASS\",\"findings\":[]}";

    static String fail(String code, String locator) {
        return "{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"FAIL\",\"findings\":[{\"code\":\"" + code
                + "\",\"locator\":\"" + locator + "\"}]}";
    }
}
