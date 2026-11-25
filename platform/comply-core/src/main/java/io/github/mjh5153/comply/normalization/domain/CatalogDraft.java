package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.util.Objects;
import java.util.UUID;

/** Workflow state for one run's units, kept apart from the immutable content (DATA-10, NORM-03). */
@Implements({"DATA-10", "NORM-03"})
public record CatalogDraft(UUID draftId, UUID runId, DraftState state, long version, RecordedInstant createdAt) {
    public CatalogDraft {
        Objects.requireNonNull(draftId, "draftId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(createdAt, "createdAt");
        if (version < 0) {
            throw new IllegalArgumentException("version must not be negative");
        }
    }
}
