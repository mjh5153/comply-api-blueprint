package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.UUID;

/** The proposal keyset position: unit_locator, then proposal_id. */
@Implements({"RGW-API-03"})
public record ProposalKey(String unitLocator, UUID proposalId) {
    public ProposalKey {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(proposalId, "proposalId");
    }
}
