package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.Objects;

/** Every version a scan pins (FR-10, INV-04). Classifier, prompt and model are null in P4a (decision 17). */
@Implements({"FR-10", "INV-04"})
public record PinnedVersions(CatalogVersionId catalog, RulesetVersionId ruleset, String engineVersion,
                             String classifierVersion, String promptVersion, String modelVersion) {
    public PinnedVersions {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(ruleset, "ruleset");
        if (engineVersion == null || !engineVersion.matches("^engine/[1-9][0-9]*$")) {
            throw new IllegalArgumentException("engineVersion must be engine/<n>");
        }
        if (!ruleset.equals(RulesetVersionId.boundTo(catalog))) {
            throw new IllegalArgumentException("ruleset must be bound to the catalog version");
        }
    }
}
