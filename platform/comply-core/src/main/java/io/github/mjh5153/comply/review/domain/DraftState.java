package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.EnumSet;
import java.util.Set;

/**
 * Umbrella §6.3: DRAFT_PARSED -> [DRAFT_AI_PROPOSED] -> VALIDATED -> HUMAN_APPROVED -> PUBLISHED -> SUPERSEDED |
 * WITHDRAWN; any pre-publish state -> REJECTED. Status lives on workflow records, never on content (NORM-03, DATA-10).
 * P2b only creates DRAFT_PARSED; the other transitions are used from P3 (AGT-02).
 */
@Implements({"NORM-03", "AGT-02", "DATA-10"})
public enum DraftState {
    DRAFT_PARSED,
    DRAFT_AI_PROPOSED,
    VALIDATED,
    HUMAN_APPROVED,
    PUBLISHED,
    SUPERSEDED,
    WITHDRAWN,
    REJECTED;

    public boolean canMoveTo(DraftState next) {
        return targets().contains(next);
    }

    public boolean isTerminal() {
        return targets().isEmpty();
    }

    private Set<DraftState> targets() {
        switch (this) {
            case DRAFT_PARSED:
                return EnumSet.of(DRAFT_AI_PROPOSED, VALIDATED, REJECTED);
            case DRAFT_AI_PROPOSED:
                return EnumSet.of(VALIDATED, REJECTED);
            case VALIDATED:
                return EnumSet.of(HUMAN_APPROVED, REJECTED);
            case HUMAN_APPROVED:
                return EnumSet.of(PUBLISHED, REJECTED);
            case PUBLISHED:
                return EnumSet.of(SUPERSEDED, WITHDRAWN);
            default:
                return EnumSet.noneOf(DraftState.class);
        }
    }
}
