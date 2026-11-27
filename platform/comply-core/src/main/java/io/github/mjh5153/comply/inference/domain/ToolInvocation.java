package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.Objects;
import java.util.UUID;

/** One tool call by the agent: the argument hash and result count only, never the arguments (INV-18, AGT-21). */
@Implements({"INV-18", "AGT-21"})
public record ToolInvocation(UUID invocationId, UUID agentRunId, ToolName tool, ContentHash argumentHash,
        PolicyDecision decision, int resultCount, RecordedInstant recordedAt) {
    public ToolInvocation {
        Objects.requireNonNull(invocationId, "invocationId");
        Objects.requireNonNull(agentRunId, "agentRunId");
        Objects.requireNonNull(tool, "tool");
        Objects.requireNonNull(argumentHash, "argumentHash");
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(recordedAt, "recordedAt");
    }
}
