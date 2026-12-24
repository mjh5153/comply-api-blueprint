package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Implements({"FR-07", "FR-13", "RKG-09"})
public record ReviewResult(UUID draftId, DraftState state, long version, ReviewOutcome outcome, List<FindingCode> findings,
                           CatalogVersionId catalogVersionId, RulesetVersionId rulesetVersionId,
                           CarryCounts carryForward) {
    public ReviewResult {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(outcome, "outcome");
        findings = List.copyOf(findings);
    }

    /** Every action but publish: no carry-forward counts. */
    public ReviewResult(UUID draftId, DraftState state, long version, ReviewOutcome outcome, List<FindingCode> findings,
                        CatalogVersionId catalogVersionId, RulesetVersionId rulesetVersionId) {
        this(draftId, state, version, outcome, findings, catalogVersionId, rulesetVersionId, null);
    }
}
