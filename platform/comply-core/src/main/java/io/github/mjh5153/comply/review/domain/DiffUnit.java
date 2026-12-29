package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/**
 * One unit of a catalog side as the diff sees it. normalizedText and formatHash come from the adapters' normalizer
 * (version 1) and are both null when the body has a shape the normalizer does not know.
 */
@Implements({"RKG-17"})
public record DiffUnit(String locator, UUID runId, boolean copy, ContentHash bodyHash, String parent, int ordinal,
                       String kind, String normalizedText, ContentHash formatHash) {
    public DiffUnit {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(bodyHash, "bodyHash");
        Objects.requireNonNull(kind, "kind");
        if ((normalizedText == null) != (formatHash == null)) {
            throw new IllegalArgumentException("normalizedText and formatHash are null together");
        }
    }

    public CatalogUnit catalogUnit() {
        return new CatalogUnit(locator, runId, bodyHash, copy);
    }
}
