package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The outcome of one run: reason is null when the run staged its proposals. */
@Implements({"ARCH-13", "INV-20"})
public record RunResult(UUID runId, AgentRunState state, FailReason reason, List<UUID> proposalIds) {
    public RunResult {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(state, "state");
        proposalIds = List.copyOf(proposalIds);
    }
}
