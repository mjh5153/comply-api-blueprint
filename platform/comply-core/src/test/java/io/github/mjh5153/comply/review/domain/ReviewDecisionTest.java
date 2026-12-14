package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DATA-18", "DATA-17"})
class ReviewDecisionTest {
    static final UUID DRAFT = UUID.fromString("5f0e8c2a-1b7d-4c55-9a43-0c1d2e3f4a5b");
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z"));

    static ReviewDecision decision(ReviewAction action, ReviewOutcome outcome, RejectReason reason, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), DRAFT, action, outcome, "reviewer-1", action.requiredRole(), AT,
                reason, findings, null);
    }

    @Test
    @Tag("DATA-18")
    void DATA18_oneReviewRecordCarriesActionOutcomeActorRoleTimeReasonAndFindings() {
        ReviewDecision failed = decision(ReviewAction.VALIDATE, ReviewOutcome.FAILED, null,
                List.of(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.LOCATOR_MISSING));
        assertThat(failed.findings()).containsExactly(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.LOCATOR_MISSING);
        assertThat(decision(ReviewAction.REJECT, ReviewOutcome.SUCCEEDED, RejectReason.OUT_OF_SCOPE, List.of()).reason())
                .isEqualTo(RejectReason.OUT_OF_SCOPE);
        assertThat(failed.toString()).doesNotContain("reviewer-1");

        assertThatThrownBy(() -> decision(ReviewAction.REJECT, ReviewOutcome.SUCCEEDED, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.APPROVE, ReviewOutcome.SUCCEEDED, RejectReason.OTHER, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.PUBLISH, ReviewOutcome.FAILED, null, List.of(FindingCode.CURRENT_CONFLICT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.VALIDATE, ReviewOutcome.FAILED, null, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> decision(ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, null, List.of(FindingCode.LOCATOR_MISSING)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.PUBLISH, ReviewOutcome.SUCCEEDED,
                "p", ReviewRole.CATALOG_REVIEWER, AT, null, List.of(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.APPROVE, ReviewOutcome.SUCCEEDED,
                " ", ReviewRole.CATALOG_REVIEWER, AT, null, List.of(), null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DATA-17")
    void DATA17_aProposalDecisionNamesItsProposalAndOnlyARejectCarriesAReason() {
        UUID proposal = UUID.randomUUID();
        ReviewDecision accept = new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.ACCEPT_PROPOSAL,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, AcceptReason.ENTAILED_AS_CITED,
                List.of(), proposal);
        assertThat(accept.proposalId()).isEqualTo(proposal);
        assertThat(new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.REJECT_PROPOSAL, ReviewOutcome.SUCCEEDED,
                "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, RejectReason.NOT_ENTAILED, List.of(), proposal)
                .reason()).isEqualTo(RejectReason.NOT_ENTAILED);
        // a proposal action needs a proposal; a draft action must not name one
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.ACCEPT_PROPOSAL,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, AcceptReason.ENTAILED_AS_CITED,
                List.of(), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.VALIDATE,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, null, List.of(), proposal))
                .isInstanceOf(IllegalArgumentException.class);
        // REJECT_PROPOSAL needs a reject reason; ACCEPT_PROPOSAL needs an accept reason (RGW-API-11)
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.REJECT_PROPOSAL,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, null, List.of(), proposal))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.ACCEPT_PROPOSAL,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, RejectReason.OTHER, List.of(),
                proposal)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.ACCEPT_PROPOSAL,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, null, List.of(), proposal))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.REJECT_PROPOSAL,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, AcceptReason.MINOR_WORDING_ONLY,
                List.of(), proposal)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ReviewDecision(UUID.randomUUID(), DRAFT, ReviewAction.APPROVE,
                ReviewOutcome.SUCCEEDED, "reviewer-1", ReviewRole.CATALOG_REVIEWER, AT, AcceptReason.ENTAILED_AS_CITED,
                List.of(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ReviewAction.ACCEPT_PROPOSAL.requiredRole()).isEqualTo(ReviewRole.CATALOG_REVIEWER);
        assertThat(ReviewAction.REJECT_PROPOSAL.requiredRole()).isEqualTo(ReviewRole.CATALOG_REVIEWER);
    }
}
