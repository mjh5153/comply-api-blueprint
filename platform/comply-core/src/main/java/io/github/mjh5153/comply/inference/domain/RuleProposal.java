package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.Predicate;
import java.util.List;
import java.util.Objects;

/** The rule-proposal/1 output: one proposed applicability predicate for one unit. */
@Implements({"FR-06", "AGT-14", "AGT-17", "DATA-34"})
public record RuleProposal(String unitLocator, Predicate predicate, List<String> requiredFacts,
        List<String> ambiguities, Confidence confidence, List<String> supportingLocators, String operation) {
    public static final String OPERATION = "stage_rule_proposal";
    public static final int MAX_AMBIGUITIES = 5;
    public static final int MAX_SUPPORTING = 10;

    public RuleProposal {
        Objects.requireNonNull(unitLocator, "unitLocator");
        Objects.requireNonNull(predicate, "predicate");
        Objects.requireNonNull(confidence, "confidence");
        Objects.requireNonNull(operation, "operation");
        requiredFacts = List.copyOf(requiredFacts);
        ambiguities = List.copyOf(ambiguities);
        supportingLocators = List.copyOf(supportingLocators);
        if (ambiguities.size() > MAX_AMBIGUITIES) {
            throw new IllegalArgumentException("at most " + MAX_AMBIGUITIES + " ambiguities");
        }
        if (supportingLocators.isEmpty() || supportingLocators.size() > MAX_SUPPORTING) {
            throw new IllegalArgumentException("supporting locators need 1.." + MAX_SUPPORTING);
        }
    }

    /** What the verifier may see: no ambiguities, confidence or other self-assessment (AGT-17). */
    public VerifierView forVerifier() {
        return new VerifierView(unitLocator, predicate, requiredFacts, supportingLocators);
    }
}
