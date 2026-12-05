package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.DecisionEntry;
import java.util.List;

@Implements({"RGW-API-02", "RGW-API-04"})
public record DecisionResponse(String action, String outcome, String role, String subjectRef, String reason,
        List<String> findings, String decidedAt) {
    public static DecisionResponse of(DecisionEntry e) {
        return new DecisionResponse(e.action(), e.outcome(), e.role(), e.subjectRef(), e.reason(), e.findings(),
                e.decidedAt().toString());
    }

    public static List<DecisionResponse> list(List<DecisionEntry> entries) {
        return entries.stream().map(DecisionResponse::of).toList();
    }
}
