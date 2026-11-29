package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** A legal hold on a tenant: active until released. The reason is a code, never free text (INV-14). */
@Implements({"INV-14"})
public record LegalHold(UUID holdId, String reasonCode, Instant placedAt, String placedBy,
        Optional<Instant> releasedAt, Optional<String> releasedBy) {
    public LegalHold {
        Objects.requireNonNull(holdId, "holdId");
        Objects.requireNonNull(reasonCode, "reasonCode");
        Objects.requireNonNull(placedAt, "placedAt");
        Objects.requireNonNull(placedBy, "placedBy");
        Objects.requireNonNull(releasedAt, "releasedAt");
        Objects.requireNonNull(releasedBy, "releasedBy");
    }

    public boolean active() {
        return releasedAt.isEmpty();
    }
}
