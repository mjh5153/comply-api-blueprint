package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The one general review record (DATA-18). Insert-only. */
@Implements({"DATA-18", "FR-07", "AGT-05", "DATA-17", "RGW-API-11"})
public record ReviewDecision(UUID decisionId, UUID draftId, ReviewAction action, ReviewOutcome outcome, String subjectRef,
                             ReviewRole role, RecordedInstant decidedAt, DecisionReason reason, List<FindingCode> findings,
                             UUID proposalId) {
    public ReviewDecision {
        Objects.requireNonNull(decisionId, "decisionId");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(decidedAt, "decidedAt");
        findings = List.copyOf(findings);
        if (subjectRef == null || subjectRef.isBlank() || subjectRef.length() > 200) {
            throw new IllegalArgumentException("subjectRef must be 1..200 characters");
        }
        if (role != action.requiredRole()) {
            throw new IllegalArgumentException("role does not match the action");
        }
        boolean rejects = action == ReviewAction.REJECT || action == ReviewAction.REJECT_PROPOSAL;
        boolean accepts = action == ReviewAction.ACCEPT_PROPOSAL;
        if (rejects != reason instanceof RejectReason || accepts != reason instanceof AcceptReason) {
            throw new IllegalArgumentException(
                    "a reject needs a reject reason, an accept needs an accept reason, any other action none");
        }
        if (action.onProposal() != (proposalId != null)) {
            throw new IllegalArgumentException("a proposal id is required for a proposal action and only for one");
        }
        if (outcome == ReviewOutcome.FAILED && action != ReviewAction.VALIDATE) {
            throw new IllegalArgumentException("only VALIDATE can fail");
        }
        if ((outcome == ReviewOutcome.FAILED) != !findings.isEmpty()) {
            throw new IllegalArgumentException("findings are required for a failed VALIDATE and only then");
        }
    }

    /** Never prints the subject reference (OBS-03). */
    @Override
    public String toString() {
        return "ReviewDecision[decisionId=" + decisionId + ", action=" + action + ", outcome=" + outcome + "]";
    }
}
