package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ProposalDecisionRepository;
import io.github.mjh5153.comply.review.domain.AcceptReason;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalRecord;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DATA-17", "ARCH-18"})
class ProposalReviewServiceTest {
    static final UUID DRAFT = UUID.randomUUID();

    static final class Proposals implements ProposalDecisionRepository {
        final Map<UUID, ProposalRecord> rows = new HashMap<>();
        final List<ReviewDecision> decisions = new ArrayList<>();
        boolean loseRace;

        UUID add(DraftState draftState, ProposalStatus status) {
            UUID id = UUID.randomUUID();
            rows.put(id, new ProposalRecord(id, DRAFT, draftState, status, 0));
            return id;
        }

        @Override
        public Optional<ProposalRecord> find(UUID draftId, UUID proposalId) {
            return Optional.ofNullable(rows.get(proposalId)).filter(p -> p.draftId().equals(draftId));
        }

        @Override
        public boolean decide(ReviewDecision decision, long expectedVersion, ProposalStatus from, ProposalStatus to) {
            ProposalRecord p = rows.get(decision.proposalId());
            if (loseRace || p.version() != expectedVersion || p.status() != from) {
                return false;
            }
            rows.put(p.proposalId(), new ProposalRecord(p.proposalId(), p.draftId(), p.draftState(), to,
                    p.version() + 1));
            decisions.add(decision);
            return true;
        }
    }

    final Proposals proposals = new Proposals();
    final ProposalReviewService service = new ProposalReviewService(proposals, ReviewFakes.CLOCK);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");

    @Test
    @Tag("DATA-17")
    @Tag("ARCH-18")
    void DATA17_ARCH18_acceptAndRejectFollowTheProposalStateMachineAndRecordADecision() {
        UUID open = proposals.add(DraftState.DRAFT_AI_PROPOSED, ProposalStatus.AI_PROPOSED);
        assertThat(service.accept(DRAFT, open, reviewer, AcceptReason.ENTAILED_AS_CITED))
                .isEqualTo(new ProposalDecisionResult(open, ProposalStatus.ACCEPTED));
        assertThat(proposals.decisions).singleElement().satisfies(d -> {
            assertThat(d.action()).isEqualTo(ReviewAction.ACCEPT_PROPOSAL);
            assertThat(d.proposalId()).isEqualTo(open);
            assertThat(d.draftId()).isEqualTo(DRAFT);
            assertThat(d.reason()).isEqualTo(AcceptReason.ENTAILED_AS_CITED);
        });
        // a decided proposal cannot be decided again
        ReviewServiceTest.assertCode(() -> service.reject(DRAFT, open, reviewer, RejectReason.NOT_ENTAILED),
                ReviewErrorCode.ILLEGAL_TRANSITION);

        UUID failed = proposals.add(DraftState.DRAFT_AI_PROPOSED, ProposalStatus.VERIFIER_FAILED);
        ReviewServiceTest.assertCode(() -> service.accept(DRAFT, failed, reviewer, AcceptReason.ENTAILED_AS_CITED), ReviewErrorCode.ILLEGAL_TRANSITION);
        assertThat(service.reject(DRAFT, failed, reviewer, RejectReason.LOGIC_ERROR).status())
                .isEqualTo(ProposalStatus.REJECTED);
        assertThat(proposals.decisions.get(1).reason()).isEqualTo(RejectReason.LOGIC_ERROR);

        // the draft must still be DRAFT_AI_PROPOSED
        UUID moved = proposals.add(DraftState.VALIDATED, ProposalStatus.AI_PROPOSED);
        ReviewServiceTest.assertCode(() -> service.accept(DRAFT, moved, reviewer, AcceptReason.ENTAILED_AS_CITED), ReviewErrorCode.ILLEGAL_TRANSITION);
        ReviewServiceTest.assertCode(() -> service.accept(DRAFT, UUID.randomUUID(), reviewer, AcceptReason.ENTAILED_AS_CITED),
                ReviewErrorCode.PROPOSAL_NOT_FOUND);
        ReviewServiceTest.assertCode(() -> service.accept(UUID.randomUUID(), open, reviewer, AcceptReason.ENTAILED_AS_CITED),
                ReviewErrorCode.PROPOSAL_NOT_FOUND);
        ReviewServiceTest.assertCode(() -> service.accept(DRAFT, open, ReviewFakes.publisher("publisher-1"), AcceptReason.ENTAILED_AS_CITED),
                ReviewErrorCode.MISSING_ROLE);

        UUID raced = proposals.add(DraftState.DRAFT_AI_PROPOSED, ProposalStatus.AI_PROPOSED);
        proposals.loseRace = true;
        ReviewServiceTest.assertCode(() -> service.accept(DRAFT, raced, reviewer, AcceptReason.ENTAILED_AS_CITED), ReviewErrorCode.CONCURRENT_UPDATE);
        assertThat(proposals.decisions).hasSize(2);
    }
}
