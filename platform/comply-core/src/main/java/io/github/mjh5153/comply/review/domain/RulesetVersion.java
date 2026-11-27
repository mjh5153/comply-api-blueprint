package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.util.Objects;

/** Binds exactly one catalog version. It holds the accepted rules published with it, possibly none (decision 5). */
@Implements({"INV-01", "AGT-22", "NORM-17", "DATA-11", "AC-05"})
public record RulesetVersion(RulesetVersionId id, CatalogVersionId catalogVersionId, int ruleCount, Scope scope) {
    public RulesetVersion {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(catalogVersionId, "catalogVersionId");
        if (!id.equals(RulesetVersionId.boundTo(catalogVersionId))) {
            throw new IllegalArgumentException("ruleset id must match its catalog version");
        }
        if (ruleCount < 0) {
            throw new IllegalArgumentException("ruleCount must be >= 0");
        }
        if (!(scope instanceof Scope.SharedCatalog)) {
            throw new IllegalArgumentException("a ruleset version is shared-catalog scoped");
        }
    }

    /** The ruleset published with a catalog version: its accepted rules (decision 5). */
    public static RulesetVersion forRules(CatalogVersion catalog, int ruleCount) {
        return new RulesetVersion(RulesetVersionId.boundTo(catalog.id()), catalog.id(), ruleCount, Scope.sharedCatalog());
    }

    public static RulesetVersion emptyFor(CatalogVersion catalog) {
        return forRules(catalog, 0);
    }
}
