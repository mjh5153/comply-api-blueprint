package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The per-rule record of spec §6 (SCAN-19, SCAN-20). locators: the unit locator, then supporting locators. */
@Implements({"SCAN-19", "SCAN-20", "FR-11"})
public record RuleOutcome(UUID ruleId, ContentHash predicateHash, ApplicabilityStatus status, Kleene value,
                          ReviewStatus reviewStatus, TraceNode trace, List<String> matched, List<String> unmatched,
                          List<String> factsUsed, List<String> missingFacts, List<String> locators,
                          Instant evaluatedAt, String engineVersion) {
    public RuleOutcome {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(predicateHash, "predicateHash");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(reviewStatus, "reviewStatus");
        Objects.requireNonNull(trace, "trace");
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        Objects.requireNonNull(engineVersion, "engineVersion");
        matched = List.copyOf(matched);
        unmatched = List.copyOf(unmatched);
        factsUsed = List.copyOf(factsUsed);
        missingFacts = List.copyOf(missingFacts);
        locators = List.copyOf(locators);
    }
}
