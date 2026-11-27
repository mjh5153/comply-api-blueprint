package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/**
 * One trust-boundary crossing: ids, hashes, counts and codes only (OBS-27, DATA-32). A HUMAN_DECISION crosses no
 * agent run, so its agentRunId and stage are null.
 */
@Implements({"OBS-27", "DATA-32"})
public record BoundaryEvent(Boundary boundary, UUID agentRunId, UUID draftId, AgentStage stage, UUID proposalId,
        ContentHash inputHash, ContentHash outputHash, int inputTokens, int outputTokens, String outcome,
        FailReason reason) {
    public BoundaryEvent {
        Objects.requireNonNull(boundary, "boundary");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(outcome, "outcome");
    }
}
