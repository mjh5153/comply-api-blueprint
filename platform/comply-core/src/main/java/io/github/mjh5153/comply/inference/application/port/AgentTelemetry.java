package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.BoundaryEvent;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.RunResult;
import java.time.Duration;
import java.util.function.Supplier;

@Implements({"OBS-14", "OBS-26", "OBS-27"})
public interface AgentTelemetry {
    /** Wraps a whole run (the comply.agent.run span). */
    RunResult observeRun(Supplier<RunResult> run);

    void modelCall(AgentStage stage, boolean succeeded, Duration latency, int inputTokens, int outputTokens,
            long costMicros);

    void structuredOutputFailure(AgentStage stage);

    void runEnded(AgentRunState state, FailReason reason);

    void boundary(BoundaryEvent event);
}
