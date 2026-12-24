package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.Objects;
import java.util.UUID;

/** One recorded reviewer answer (rule_carry_decision). Only the newest per (draft, locator) counts. */
@Implements({"RKG-03", "RKG-06"})
public record CarryDecision(UUID decisionId, UUID draftId, String unitLocator, UUID baseRuleId, ContentHash baseHash,
                            CarryChoice choice, CarryReason reason, String subjectRef, RecordedInstant decidedAt) {
    public CarryDecision {
        Objects.requireNonNull(decisionId, "decisionId");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(baseRuleId, "baseRuleId");
        Objects.requireNonNull(baseHash, "baseHash");
        Objects.requireNonNull(choice, "choice");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(subjectRef, "subjectRef");
        Objects.requireNonNull(decidedAt, "decidedAt");
    }

    /** Newest first: decided_at, then decision_id as its string, which matches PostgreSQL uuid ordering. */
    boolean newerThan(CarryDecision other) {
        int byTime = decidedAt.value().compareTo(other.decidedAt.value());
        return byTime != 0 ? byTime > 0 : decisionId.toString().compareTo(other.decisionId.toString()) > 0;
    }
}
