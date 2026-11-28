package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A catalog_rule of a published ruleset, as the engine reads it. */
@Implements({"DOM-03"})
public record PublishedRule(UUID ruleId, String unitLocator, Predicate predicate, ContentHash predicateHash,
                            List<String> supportingLocators) {
    public PublishedRule {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicate, "predicate");
        Objects.requireNonNull(predicateHash, "predicateHash");
        supportingLocators = List.copyOf(supportingLocators);
    }
}
