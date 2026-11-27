package io.github.mjh5153.comply.inference.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import java.util.Objects;
import java.util.UUID;

/** The only context a tool sees: the run and its own draft (AGT-26). */
@Implements({"AGT-03", "AGT-26"})
public record RunContext(UUID agentRunId, DraftContext draft) {
    public RunContext {
        Objects.requireNonNull(agentRunId, "agentRunId");
        Objects.requireNonNull(draft, "draft");
    }
}
