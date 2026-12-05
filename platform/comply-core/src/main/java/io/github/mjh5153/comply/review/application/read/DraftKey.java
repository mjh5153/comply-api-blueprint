package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** The draft keyset position: created_at descending, then draft_id descending. */
@Implements({"RGW-API-01"})
public record DraftKey(Instant createdAt, UUID draftId) {
    public DraftKey {
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(draftId, "draftId");
    }
}
