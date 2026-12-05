package io.github.mjh5153.comply.review.application.read;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.List;

/** One review_decision row as an operator sees it. */
@Implements({"RGW-API-02", "RGW-API-04"})
public record DecisionEntry(String action, String outcome, String role, String subjectRef, String reason,
        List<String> findings, Instant decidedAt) {
    public DecisionEntry {
        findings = List.copyOf(findings);
    }
}
