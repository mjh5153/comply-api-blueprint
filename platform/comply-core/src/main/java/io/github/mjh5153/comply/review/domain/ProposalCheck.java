package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.UUID;

/** What validation needs to know about one proposal, precomputed by the adapter (decision 12). */
@Implements({"DATA-34", "AC-05"})
public record ProposalCheck(UUID proposalId, ProposalStatus status, boolean predicateValid, boolean factsDefined,
                            boolean locatorsPresent) {
    public ProposalCheck {
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(status, "status");
    }
}
