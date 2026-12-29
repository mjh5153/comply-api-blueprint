package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A diff as stored for a publication (RKG-22): its header, the normalizer version that made it, and its rows. */
@Implements({"RKG-22"})
public record StoredDiff(DiffHeader header, int normalizerVersion, DiffResult result) {
    public StoredDiff {
        Objects.requireNonNull(header, "header");
        Objects.requireNonNull(result, "result");
    }
}
