package io.github.mjh5153.comply.review.domain;

import static io.github.mjh5153.comply.review.domain.DraftState.DRAFT_AI_PROPOSED;
import static io.github.mjh5153.comply.review.domain.DraftState.DRAFT_PARSED;
import static io.github.mjh5153.comply.review.domain.DraftState.HUMAN_APPROVED;
import static io.github.mjh5153.comply.review.domain.DraftState.PUBLISHED;
import static io.github.mjh5153.comply.review.domain.DraftState.REJECTED;
import static io.github.mjh5153.comply.review.domain.DraftState.SUPERSEDED;
import static io.github.mjh5153.comply.review.domain.DraftState.VALIDATED;
import static io.github.mjh5153.comply.review.domain.DraftState.WITHDRAWN;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-03", "AGT-02", "DATA-10"})
class DraftStateTest {
    @Test
    @Tag("NORM-03")
    @Tag("AGT-02")
    @Tag("DATA-10")
    void NORM03_AGT02_DATA10_draftTransitionsFollowTheUmbrellaMachineExactly() {
        assertThat(targets(DRAFT_PARSED)).containsExactlyInAnyOrder(DRAFT_AI_PROPOSED, VALIDATED, REJECTED);
        assertThat(targets(DRAFT_AI_PROPOSED)).containsExactlyInAnyOrder(VALIDATED, REJECTED);
        assertThat(targets(VALIDATED)).containsExactlyInAnyOrder(HUMAN_APPROVED, REJECTED);
        assertThat(targets(HUMAN_APPROVED)).containsExactlyInAnyOrder(PUBLISHED, REJECTED);
        assertThat(targets(PUBLISHED)).containsExactlyInAnyOrder(SUPERSEDED, WITHDRAWN);
        for (DraftState terminal : EnumSet.of(SUPERSEDED, WITHDRAWN, REJECTED)) {
            assertThat(terminal.isTerminal()).isTrue();
            assertThat(targets(terminal)).isEmpty();
        }
        assertThat(DRAFT_PARSED.canMoveTo(PUBLISHED)).isFalse();
        assertThat(DRAFT_AI_PROPOSED.canMoveTo(HUMAN_APPROVED)).isFalse();
    }

    private static Set<DraftState> targets(DraftState from) {
        Set<DraftState> result = EnumSet.noneOf(DraftState.class);
        for (DraftState to : DraftState.values()) {
            if (from.canMoveTo(to)) {
                result.add(to);
            }
        }
        return result;
    }
}
