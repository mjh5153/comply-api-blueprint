package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/** The decoded model output: one item per rule. */
@Implements({"AGT-20", "SCAN-22"})
public record Explanation(List<ExplanationItem> items) {
    public Explanation {
        items = List.copyOf(items);
    }
}
