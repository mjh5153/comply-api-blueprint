package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import java.util.List;
import java.util.Objects;

/**
 * What the model may see of one rule outcome: its stored status, the evaluation trace (path, operator and value per
 * node, no fact names or values), the matched paths, the missing fact names and the evidence locators it may cite.
 */
@Implements({"AGT-19"})
public record RuleEvidence(String ruleId, ApplicabilityStatus status, List<String> trace, List<String> matched,
                           List<String> missingFacts, List<String> locators) {
    public RuleEvidence {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(status, "status");
        trace = List.copyOf(trace);
        matched = List.copyOf(matched);
        missingFacts = List.copyOf(missingFacts);
        locators = List.copyOf(locators);
    }
}
