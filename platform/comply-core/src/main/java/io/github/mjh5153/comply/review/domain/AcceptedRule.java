package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** An accepted proposal as publication copies it into catalog_rule (AC-05, decision 5). */
@Implements({"AC-05", "FR-06"})
public record AcceptedRule(UUID proposalId, String unitLocator, String predicateJson, ContentHash predicateHash,
                           List<String> supportingLocators) {
    public AcceptedRule {
        Objects.requireNonNull(proposalId, "proposalId");
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicateJson, "predicateJson");
        Objects.requireNonNull(predicateHash, "predicateHash");
        supportingLocators = List.copyOf(supportingLocators);
        if (supportingLocators.isEmpty()) {
            throw new IllegalArgumentException("a rule cites at least one locator");
        }
    }
}
