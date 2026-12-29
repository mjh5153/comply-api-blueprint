package io.github.mjh5153.comply.review.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Read side of the catalog diff (RKG-22); every method is one read-only transaction. */
@Implements({"RKG-22"})
public interface CatalogDiffReadRepository {
    /** The catalog version the current-published pointer names; empty before the first publication. */
    Optional<CatalogVersionId> currentCatalog();

    DiffSide side(List<UUID> runIds);

    List<DiffRule> rules(RulesetVersionId ruleset);

    Optional<StoredDiff> stored(CatalogVersionId id);

    /** The catalog version a published draft produced, if any. */
    Optional<CatalogVersionId> publishedVersionOf(UUID draftId);
}
