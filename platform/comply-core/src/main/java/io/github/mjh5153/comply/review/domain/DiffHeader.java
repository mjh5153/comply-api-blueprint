package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.Instant;
import java.util.UUID;

/** from* are null for the first publication. */
@Implements({"RKG-16"})
public record DiffHeader(UUID diffId, CatalogVersionId to, CatalogVersionId from, RulesetVersionId toRuleset,
                         RulesetVersionId fromRuleset, DiffOrigin origin, Instant computedAt) {
}
