package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.UUID;

/** A proposal and its draft's state, as a decision reads them. */
@Implements({"DATA-17", "ARCH-18"})
public record ProposalRecord(UUID proposalId, UUID draftId, DraftState draftState, ProposalStatus status,
                             long version) {
    public ProposalRecord {
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(draftState, "draftState");
        Objects.requireNonNull(status, "status");
    }
}
