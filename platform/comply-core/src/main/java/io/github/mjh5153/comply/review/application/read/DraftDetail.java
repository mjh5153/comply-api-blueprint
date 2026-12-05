package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/** A draft, its latest VALIDATE decision (null if never validated) and its draft-level decisions, oldest first. */
@Implements({"RGW-API-02"})
public record DraftDetail(DraftSummary summary, DecisionEntry latestValidation, List<DecisionEntry> history) {
    public DraftDetail {
        history = List.copyOf(history);
    }
}
