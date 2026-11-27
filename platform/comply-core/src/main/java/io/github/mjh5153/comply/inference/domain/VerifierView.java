package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.Predicate;
import java.util.List;
import java.util.Objects;

/** The proposal as the verifier sees it: no ambiguities, confidence or reasoning (AGT-17). */
@Implements({"AGT-17"})
public record VerifierView(String unitLocator, Predicate predicate, List<String> requiredFacts,
        List<String> supportingLocators) {
    public VerifierView {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicate, "predicate");
        requiredFacts = List.copyOf(requiredFacts);
        supportingLocators = List.copyOf(supportingLocators);
    }
}
