package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.AgentRunRecord;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.InferenceRecord;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.UUID;

@Implements({"AGT-21", "OBS-26", "ARCH-13"})
public interface AgentRecordRepository {
    /** Inserts the STARTED run. False when another run on the draft is still active (one-active-run index). */
    boolean start(AgentRunRecord run);

    void advance(UUID agentRunId, AgentRunState state, int iterations);

    void finish(UUID agentRunId, AgentRunState state, FailReason reason, int iterations, boolean withinBudget,
            RecordedInstant endedAt);

    void inference(InferenceRecord record);

    void tool(ToolInvocation invocation);
}
