package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.UUID;

@Implements({"FR-07"})
public record LockedDraft(UUID draftId, UUID runId, DraftState state, long version) {
}
