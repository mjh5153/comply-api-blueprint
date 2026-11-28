package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;

/**
 * body: the tree with exception nodes neutral (TRUE); unless: OR of every exception's unless (FALSE when none);
 * effective: body AND NOT unless (decision 1; exceptions only at the root or directly under all). Lists are sorted (facts) or in tree order (paths).
 */
@Implements({"INV-08", "DEC-AST"})
public record Evaluation(Kleene body, Kleene unless, Kleene effective, TraceNode trace, List<String> factsUsed,
                         List<String> missingFacts, List<String> matched, List<String> unmatched) {
    public Evaluation {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(unless, "unless");
        Objects.requireNonNull(effective, "effective");
        Objects.requireNonNull(trace, "trace");
        factsUsed = List.copyOf(factsUsed);
        missingFacts = List.copyOf(missingFacts);
        matched = List.copyOf(matched);
        unmatched = List.copyOf(unmatched);
    }
}
