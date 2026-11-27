package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ProposalRecord;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import java.util.Optional;
import java.util.UUID;

/** Proposal decisions: one transaction moves the proposal and records the review decision (DATA-17). */
@Implements({"DATA-17", "ARCH-18"})
public interface ProposalDecisionRepository {
    Optional<ProposalRecord> find(UUID draftId, UUID proposalId);

    /**
     * Moves the proposal from -> to if it is still at expectedVersion and its draft is still DRAFT_AI_PROPOSED, and
     * inserts the decision, in one transaction. False when either guard fails.
     */
    boolean decide(ReviewDecision decision, long expectedVersion, ProposalStatus from, ProposalStatus to);
}
