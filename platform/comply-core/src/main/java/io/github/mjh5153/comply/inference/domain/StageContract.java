package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Per-stage bounds (AGT-23): schemas, size, output tokens, timeout, retry class, iteration limit and next states. */
@Implements({"AGT-23", "INV-19"})
public record StageContract(AgentStage stage, String inputSchema, String outputSchema, int maxInputBytes,
        int maxOutputTokens, Duration timeout, RetryClass retry, int iterationLimit, Set<AgentRunState> next) {
    private static final Map<AgentStage, StageContract> CONTRACTS = Map.of(
            AgentStage.CHANGE_IMPACT, new StageContract(AgentStage.CHANGE_IMPACT, "impact-input/1", "change-impact/1",
                    65536, 2048, Duration.ofSeconds(30), RetryClass.NONE, 1,
                    Set.of(AgentRunState.IMPACT_DONE, AgentRunState.FAILED_CLOSED)),
            AgentStage.RULE_PROPOSAL, new StageContract(AgentStage.RULE_PROPOSAL, "proposal-input/1", "rule-proposal/1",
                    32768, 4096, Duration.ofSeconds(30), RetryClass.NONE, 2,
                    Set.of(AgentRunState.PROPOSED, AgentRunState.FAILED_CLOSED)),
            AgentStage.VERIFIER, new StageContract(AgentStage.VERIFIER, "verifier-input/1", "verifier-findings/1",
                    32768, 2048, Duration.ofSeconds(30), RetryClass.NONE, 2,
                    Set.of(AgentRunState.VERIFIED, AgentRunState.CORRECTING, AgentRunState.FAILED_CLOSED)));

    public StageContract {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(inputSchema, "inputSchema");
        Objects.requireNonNull(outputSchema, "outputSchema");
        Objects.requireNonNull(timeout, "timeout");
        Objects.requireNonNull(retry, "retry");
        next = Set.copyOf(next);
    }

    public static StageContract of(AgentStage stage) {
        return CONTRACTS.get(stage);
    }
}
