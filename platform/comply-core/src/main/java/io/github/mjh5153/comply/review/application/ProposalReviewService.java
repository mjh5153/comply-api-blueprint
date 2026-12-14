package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ProposalDecisionRepository;
import io.github.mjh5153.comply.review.domain.AcceptReason;
import io.github.mjh5153.comply.review.domain.DecisionReason;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalRecord;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A reviewer accepts or rejects one staged rule proposal. A decision is a review decision (DATA-17, ARCH-18). */
@Implements({"DATA-17", "ARCH-18", "AC-05", "RGW-API-11"})
public final class ProposalReviewService {
    private final ProposalDecisionRepository proposals;
    private final Clock clock;

    public ProposalReviewService(ProposalDecisionRepository proposals, Clock clock) {
        this.proposals = Objects.requireNonNull(proposals, "proposals");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public ProposalDecisionResult accept(UUID draftId, UUID proposalId, ReviewActor actor, AcceptReason reason) {
        Objects.requireNonNull(reason, "reason");
        return decide(draftId, proposalId, actor, ReviewAction.ACCEPT_PROPOSAL, ProposalStatus.ACCEPTED, reason);
    }

    public ProposalDecisionResult reject(UUID draftId, UUID proposalId, ReviewActor actor, RejectReason reason) {
        Objects.requireNonNull(reason, "reason");
        return decide(draftId, proposalId, actor, ReviewAction.REJECT_PROPOSAL, ProposalStatus.REJECTED, reason);
    }

    /** Role, then existence, then the draft's state, then the proposal's transition, then the race. */
    private ProposalDecisionResult decide(UUID draftId, UUID proposalId, ReviewActor actor, ReviewAction action,
            ProposalStatus to, DecisionReason reason) {
        actor.require(action);
        ProposalRecord p = proposals.find(draftId, proposalId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.PROPOSAL_NOT_FOUND));
        if (p.draftState() != DraftState.DRAFT_AI_PROPOSED || !p.status().canMoveTo(to)) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
        ReviewDecision decision = new ReviewDecision(UUID.randomUUID(), draftId, action, ReviewOutcome.SUCCEEDED,
                actor.subjectRef(), action.requiredRole(), RecordedInstant.now(clock), reason, List.of(), proposalId);
        if (!proposals.decide(decision, p.version(), p.status(), to)) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return new ProposalDecisionResult(proposalId, to);
    }
}
