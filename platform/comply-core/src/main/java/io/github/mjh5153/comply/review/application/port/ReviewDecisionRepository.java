package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewDecision;

@Implements({"DATA-18", "FR-07"})
public interface ReviewDecisionRepository {
    /** In one transaction: compare-and-set the draft from (expectedVersion, from) to (version + 1, to), then insert the decision. False when the draft moved. */
    boolean decide(ReviewDecision decision, long expectedVersion, DraftState from, DraftState to);

    /** Insert a decision that does not move the draft (a failed VALIDATE). */
    void record(ReviewDecision decision);
}
