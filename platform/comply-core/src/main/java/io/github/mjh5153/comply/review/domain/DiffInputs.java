package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * legacyRules: the after ruleset predates V15, whose origin column was backfilled as ACCEPTED for every rule; origin
 * is then ignored and a missing rule is NOT_CARRIED (spec §10).
 */
@Implements({"RKG-16", "RKG-20"})
public record DiffInputs(DiffSide before, DiffSide after, List<DiffRule> beforeRules, List<DiffRule> afterRules,
                         boolean legacyRules, Instant publishedAt) {
    public DiffInputs {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        beforeRules = List.copyOf(beforeRules);
        afterRules = List.copyOf(afterRules);
        Objects.requireNonNull(publishedAt, "publishedAt");
    }
}
