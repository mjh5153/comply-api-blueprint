package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.DecisionEntry;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.application.read.ProposalDetail;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read-only projections for the workbench; each method runs a fixed number of statements (RGW-API-06). */
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-06"})
public interface ReviewReadRepository {
    /** Up to fetch drafts, newest first then draftId descending, strictly after the key when it is not null. */
    List<DraftSummary> drafts(DraftState state, DraftKey after, int fetch);

    Optional<DraftSummary> draft(UUID draftId);

    /** The draft's DRAFT decisions (not proposal decisions), oldest first. */
    List<DecisionEntry> draftHistory(UUID draftId);

    /**
     * Up to fetch proposals of the draft by unitLocator then proposalId, strictly after the key when it is not null.
     *
     * @throws ReviewException DRAFT_NOT_FOUND when the draft does not exist
     */
    List<ProposalSummary> proposals(UUID draftId, ProposalStatus status, ProposalKey after, int fetch);

    /** Empty unless the proposal exists and belongs to the draft. */
    Optional<ProposalDetail> proposal(UUID draftId, UUID proposalId);
}
