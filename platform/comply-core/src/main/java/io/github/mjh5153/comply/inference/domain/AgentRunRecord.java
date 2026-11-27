package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.Objects;
import java.util.UUID;

/** One agent run's identity and versions; holds hashes, counts, codes and versions only (DATA-16). */
@Implements({"AGT-21", "OBS-26"})
public record AgentRunRecord(UUID agentRunId, UUID draftId, String agentType, int agentVersion,
        String toolPolicyVersion, RecordedInstant startedAt) {
    public static final String AGENT_TYPE = "RULE_PROPOSAL_WORKFLOW";
    public static final int AGENT_VERSION = 1;
    public static final String TOOL_POLICY = "tool-policy/1";

    public AgentRunRecord {
        Objects.requireNonNull(agentRunId, "agentRunId");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(agentType, "agentType");
        Objects.requireNonNull(toolPolicyVersion, "toolPolicyVersion");
        Objects.requireNonNull(startedAt, "startedAt");
    }
}
