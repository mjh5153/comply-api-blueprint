package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Objects;
import java.util.UUID;

/** A rule of a ruleset as the diff sees it. ruleId is null for a rule planned but not yet inserted. */
@Implements({"RKG-20"})
public record DiffRule(String unitLocator, UUID ruleId, ContentHash predicateHash, RuleOrigin origin) {
    public DiffRule {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicateHash, "predicateHash");
        Objects.requireNonNull(origin, "origin");
    }

    public static DiffRule planned(PlannedRule p) {
        return new DiffRule(p.unitLocator(), null, p.predicateHash(), p.origin());
    }
}
