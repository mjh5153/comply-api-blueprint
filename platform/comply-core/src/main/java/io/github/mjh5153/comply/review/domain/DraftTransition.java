package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Every draft state change goes through here; DraftState.canMoveTo is the single source of legal moves. */
@Implements({"FR-07", "AGT-05"})
public final class DraftTransition {
    private DraftTransition() {
    }

    public static void require(DraftState from, DraftState to) {
        if (!from.canMoveTo(to)) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
    }
}
