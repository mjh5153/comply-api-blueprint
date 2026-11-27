package io.github.mjh5153.comply.runtime.api.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.AgentTelemetry;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.RunResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Agent metrics and the agent_boundary log: ids, hashes, counts and codes only (OBS-14, OBS-27, DATA-32). An exception
 * is never attached to the span, because its message could carry model or document text (OBS-03).
 */
@Implements({"OBS-14", "OBS-26", "OBS-27", "DATA-32"})
public final class MicrometerAgentTelemetry implements AgentTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(MicrometerAgentTelemetry.class);
    private final ObservationRegistry observations;
    private final MeterRegistry meters;

    public MicrometerAgentTelemetry(ObservationRegistry observations, MeterRegistry meters) {
        this.observations = Objects.requireNonNull(observations, "observations");
        this.meters = Objects.requireNonNull(meters, "meters");
    }

    @Override
    public RunResult observeRun(Supplier<RunResult> run) {
        Observation observation = Observation.start("comply.agent.run", observations);
        try (Observation.Scope scope = observation.openScope()) {
            RunResult result = run.get();
            observation.lowCardinalityKeyValue("outcome",
                    result.state() == AgentRunState.STAGED ? "staged" : "failed_closed");
            return result;
        } catch (RuntimeException e) {
            observation.lowCardinalityKeyValue("outcome", "failed_closed");
            throw e;
        } finally {
            observation.stop();
        }
    }

    @Override
    public void modelCall(AgentStage stage, boolean succeeded, Duration latency, int inputTokens, int outputTokens,
            long costMicros) {
        String s = stage.metricName();
        meters.counter("comply.agent.model.calls", "stage", s, "outcome", succeeded ? "succeeded" : "failed")
                .increment();
        meters.timer("comply.agent.model.latency", "stage", s).record(latency);
        meters.counter("comply.agent.model.tokens", "stage", s, "direction", "input").increment(inputTokens);
        meters.counter("comply.agent.model.tokens", "stage", s, "direction", "output").increment(outputTokens);
        meters.counter("comply.agent.model.cost", "stage", s).increment(costMicros);
    }

    @Override
    public void structuredOutputFailure(AgentStage stage) {
        meters.counter("comply.agent.structured_output.failures", "stage", stage.metricName()).increment();
    }

    @Override
    public void runEnded(AgentRunState state, FailReason reason) {
        meters.counter("comply.agent.runs", "outcome", state == AgentRunState.STAGED ? "staged" : "failed_closed",
                "reason", reason == null ? "none" : reason.name().toLowerCase(Locale.ROOT)).increment();
    }

    @Override
    public void boundary(BoundaryEvent e) {
        LOG.info("agent boundary", kv("event", "agent_boundary"), kv("boundary", e.boundary().name()),
                kv("agent_run_id", e.agentRunId()), kv("draft_id", e.draftId()),
                kv("stage", e.stage() == null ? null : e.stage().metricName()), kv("proposal_id", e.proposalId()),
                kv("input_hash", e.inputHash() == null ? null : e.inputHash().value()),
                kv("output_hash", e.outputHash() == null ? null : e.outputHash().value()),
                kv("input_tokens", e.inputTokens()), kv("output_tokens", e.outputTokens()),
                kv("outcome", e.outcome()), kv("reason", e.reason() == null ? null : e.reason().name()));
    }
}
