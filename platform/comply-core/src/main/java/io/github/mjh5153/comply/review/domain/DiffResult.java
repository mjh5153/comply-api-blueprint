package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;

@Implements({"RKG-16"})
public record DiffResult(List<DiffUnitRow> units, List<DiffRuleRow> rules, List<DiffCandidate> candidates,
                         List<DiffRunRow> runs, DiffCounts counts, ContentHash contentHash) {
    public DiffResult {
        units = List.copyOf(units);
        rules = List.copyOf(rules);
        candidates = List.copyOf(candidates);
        runs = List.copyOf(runs);
    }
}
