package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/**
 * One unit of a catalog as carry-forward compares it: identity and a semantic body hash, never text. {@code copy}
 * marks a unit of a copy run (CopyRun); the crawler unit of the same text is canonical.
 */
@Implements({"RKG-02", "RKG-12"})
public record CatalogUnit(String locator, UUID runId, ContentHash bodyHash, boolean copy) {
    public CatalogUnit {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(bodyHash, "bodyHash");
    }

    /** A crawler unit. */
    public CatalogUnit(String locator, UUID runId, ContentHash bodyHash) {
        this(locator, runId, bodyHash, false);
    }
}
