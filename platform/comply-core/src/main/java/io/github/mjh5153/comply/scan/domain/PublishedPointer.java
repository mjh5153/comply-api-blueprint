package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.Objects;

/** The catalog and ruleset versions the current_published pointer names. */
@Implements({"SCAN-15", "INV-01"})
public record PublishedPointer(CatalogVersionId catalog, RulesetVersionId ruleset) {
    public PublishedPointer {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(ruleset, "ruleset");
    }
}
