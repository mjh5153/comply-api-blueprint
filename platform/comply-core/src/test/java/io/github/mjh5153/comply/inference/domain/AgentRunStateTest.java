package io.github.mjh5153.comply.inference.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ARCH-13", "INV-19"})
class AgentRunStateTest {
    static final Map<AgentRunState, Set<AgentRunState>> LEGAL = Map.of(
            AgentRunState.STARTED, Set.of(AgentRunState.IMPACT_DONE, AgentRunState.FAILED_CLOSED),
            AgentRunState.IMPACT_DONE, Set.of(AgentRunState.PROPOSED, AgentRunState.STAGED, AgentRunState.FAILED_CLOSED),
            AgentRunState.PROPOSED, Set.of(AgentRunState.VERIFIED, AgentRunState.FAILED_CLOSED),
            AgentRunState.VERIFIED, Set.of(AgentRunState.CORRECTING, AgentRunState.PROPOSED, AgentRunState.STAGED,
                    AgentRunState.FAILED_CLOSED),
            AgentRunState.CORRECTING, Set.of(AgentRunState.VERIFIED, AgentRunState.FAILED_CLOSED),
            AgentRunState.STAGED, Set.of(),
            AgentRunState.FAILED_CLOSED, Set.of());

    @Test
    @Tag("ARCH-13")
    @Tag("INV-19")
    void ARCH13_INV19_everyLegalTransitionIsAllowedAndEveryOtherThrows() {
        for (AgentRunState from : AgentRunState.values()) {
            for (AgentRunState to : AgentRunState.values()) {
                if (LEGAL.get(from).contains(to)) {
                    assertThat(from.moveTo(to)).isEqualTo(to);
                } else {
                    assertThatThrownBy(() -> from.moveTo(to)).isInstanceOf(IllegalStateException.class);
                }
            }
        }
        assertThat(Arrays.stream(AgentRunState.values()).filter(AgentRunState::terminal))
                .containsExactlyInAnyOrder(AgentRunState.STAGED, AgentRunState.FAILED_CLOSED);
    }
}
