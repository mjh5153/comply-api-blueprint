package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** A rule the next ruleset will hold, with its lineage (catalog_rule row to insert). */
@Implements({"RKG-02"})
public record PlannedRule(UUID proposalId, String unitLocator, UUID runId, String predicateJson, ContentHash predicateHash,
                          List<String> supportingLocators, RuleOrigin origin, UUID carriedFrom) {
    public PlannedRule {
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(predicateJson, "predicateJson");
        Objects.requireNonNull(predicateHash, "predicateHash");
        Objects.requireNonNull(origin, "origin");
        supportingLocators = List.copyOf(supportingLocators);
        if ((origin == RuleOrigin.ACCEPTED) != (carriedFrom == null)) {
            throw new IllegalArgumentException("carriedFrom is set exactly when the rule is carried");
        }
    }
}
