package io.github.mjh5153.comply.inference.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-23"})
class StageContractTest {
    @Test
    @Tag("AGT-23")
    void AGT23_everyStageHasSchemasSizeTokenTimeoutRetryAndIterationLimits() {
        assertThat(StageContract.of(AgentStage.CHANGE_IMPACT)).isEqualTo(new StageContract(AgentStage.CHANGE_IMPACT,
                "impact-input/1", "change-impact/1", 65536, 2048, Duration.ofSeconds(30), RetryClass.NONE, 1,
                Set.of(AgentRunState.IMPACT_DONE, AgentRunState.FAILED_CLOSED)));
        assertThat(StageContract.of(AgentStage.RULE_PROPOSAL)).isEqualTo(new StageContract(AgentStage.RULE_PROPOSAL,
                "proposal-input/1", "rule-proposal/1", 32768, 4096, Duration.ofSeconds(30), RetryClass.NONE, 2,
                Set.of(AgentRunState.PROPOSED, AgentRunState.FAILED_CLOSED)));
        assertThat(StageContract.of(AgentStage.VERIFIER)).isEqualTo(new StageContract(AgentStage.VERIFIER,
                "verifier-input/1", "verifier-findings/1", 32768, 2048, Duration.ofSeconds(30), RetryClass.NONE, 2,
                Set.of(AgentRunState.VERIFIED, AgentRunState.CORRECTING, AgentRunState.FAILED_CLOSED)));
        for (AgentStage stage : AgentStage.values()) {
            assertThat(StageContract.of(stage).maxOutputTokens()).isLessThanOrEqualTo(ModelRequest.MAX_OUTPUT_TOKENS);
        }
        assertThat(Arrays.stream(AgentStage.values()).map(AgentStage::metricName))
                .containsExactly("change_impact", "rule_proposal", "verifier");
    }
}
