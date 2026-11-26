package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.util.Objects;

/** Binds exactly one catalog version. P3a rulesets hold zero rules by design until rules exist (spec §1). */
@Implements({"INV-01", "AGT-22", "NORM-17", "DATA-11"})
public record RulesetVersion(RulesetVersionId id, CatalogVersionId catalogVersionId, int ruleCount, Scope scope) {
    public RulesetVersion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(catalogVersionId, "catalogVersionId");
        if (!id.equals(RulesetVersionId.boundTo(catalogVersionId))) {
            throw new IllegalArgumentException("ruleset id must match its catalog version");
        }
        if (ruleCount != 0) {
            throw new IllegalArgumentException("P3a rulesets are empty");
        }
        if (!(scope instanceof Scope.SharedCatalog)) {
            throw new IllegalArgumentException("a ruleset version is shared-catalog scoped");
        }
    }

    public static RulesetVersion emptyFor(CatalogVersion catalog) {
        return new RulesetVersion(RulesetVersionId.boundTo(catalog.id()), catalog.id(), 0, Scope.sharedCatalog());
    }
}
