package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalRecord;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.AcceptReason;
import io.github.mjh5153.comply.review.domain.DecisionReason;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DATA-17", "ARCH-18", "AC-05"})
class JdbcProposalDecisionRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    final JdbcProposalDecisionRepository repository =
            new JdbcProposalDecisionRepository(DB.loginAs("api_rw").dataSource());

    static ReviewDecision decision(UUID draftId, UUID proposalId, ReviewAction action, DecisionReason reason) {
        return new ReviewDecision(UUID.randomUUID(), draftId, action, ReviewOutcome.SUCCEEDED, "reviewer-1",
                ReviewRole.CATALOG_REVIEWER, RecordedInstant.now(Clock.systemUTC()), reason, List.of(), proposalId);
    }

    @Test
    @Tag("DATA-17")
    @Tag("ARCH-18")
    void DATA17_ARCH18_aDecisionMovesTheProposalAndIsStoredAsAReviewDecision() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        ProposalRecord found = repository.find(staged.draftId(), staged.proposalId()).orElseThrow();
        assertThat(found.status()).isEqualTo(ProposalStatus.AI_PROPOSED);
        assertThat(found.draftState()).isEqualTo(DraftState.DRAFT_AI_PROPOSED);
        assertThat(repository.find(UUID.randomUUID(), staged.proposalId())).isEmpty();

        assertThat(repository.decide(decision(staged.draftId(), staged.proposalId(), ReviewAction.ACCEPT_PROPOSAL,
                AcceptReason.ENTAILED_AS_CITED),
                found.version(), ProposalStatus.AI_PROPOSED, ProposalStatus.ACCEPTED)).isTrue();
        // the same expected version a second time loses the race and stores no second decision
        assertThat(repository.decide(decision(staged.draftId(), staged.proposalId(), ReviewAction.REJECT_PROPOSAL,
                RejectReason.OTHER), found.version(), ProposalStatus.AI_PROPOSED, ProposalStatus.REJECTED)).isFalse();

        assertThat(DB.admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", staged.proposalId()).query(String.class).single()).isEqualTo("ACCEPTED");
        assertThat(DB.admin().sql("SELECT artifact_type || ':' || action FROM comply.review_decision "
                        + "WHERE proposal_id = :id").param("id", staged.proposalId()).query(String.class).list())
                .containsExactly("RULE_PROPOSAL:ACCEPT_PROPOSAL");
        assertThat(repository.list(staged.draftId())).singleElement().satisfies(v -> {
            assertThat(v.proposalId()).isEqualTo(staged.proposalId());
            assertThat(v.status()).isEqualTo(ProposalStatus.ACCEPTED);
        });
    }
}
