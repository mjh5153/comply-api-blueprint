package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A stored explanation of a scan result: one plain-language summary per rule, each with the clauses it cites. */
@Implements({"SCAN-22", "DEC-EXPLAIN-ONDEMAND"})
public record ExplanationResponse(UUID scanId, String promptVersion, String modelId, String resultHash,
                                  String evidenceHash, List<Item> items, Instant createdAt) {
    public record Item(String ruleId, String summary, List<String> citedLocators) {
    }

    public static ExplanationResponse of(StoredExplanation stored) {
        List<Item> items = stored.body().orElseThrow(() -> new IllegalStateException("explanation has no body"))
                .items().stream().map(i -> new Item(i.ruleId(), i.summary(), i.citedLocators())).toList();
        return new ExplanationResponse(stored.key().scanId(), stored.key().promptVersion(), stored.key().modelId(),
                stored.key().resultHash().value(), stored.key().evidenceHash().value(), items, stored.createdAt());
    }
}
