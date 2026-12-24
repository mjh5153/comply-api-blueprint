package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A published rule a new ruleset may carry: the catalog_rule row of the newest ruleset holding its run. */
@Implements({"RKG-01"})
public record BaseRule(UUID ruleId, UUID runId, UUID proposalId, String unitLocator, String predicateJson,
                       ContentHash predicateHash, List<String> supportingLocators) {
    public BaseRule {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicateJson, "predicateJson");
        Objects.requireNonNull(predicateHash, "predicateHash");
        supportingLocators = List.copyOf(supportingLocators);
    }
}
