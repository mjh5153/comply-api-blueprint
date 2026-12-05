package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import java.time.Instant;
import java.util.UUID;

/** One row of the proposal queue. Confidence values are the stored strings (LOW, MEDIUM, HIGH) or null. */
@Implements({"RGW-API-03"})
public record ProposalSummary(UUID proposalId, String unitLocator, ProposalStatus status, String confidencePredicate,
        String confidenceCitation, int findingCount, Instant stagedAt) {
    public ProposalKey key() {
        return new ProposalKey(unitLocator, proposalId);
    }
}
