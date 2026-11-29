package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.RunSummary;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** What one retention run did: counts per policy and outcome, never a record (DATA-28). */
@Implements({"DATA-14", "DATA-28"})
public record RunSummaryResponse(Instant startedAt, Map<String, Map<String, Long>> records, int tenantsVisited,
        int tenantsHeld, int deletionsAdvanced) {
    public static RunSummaryResponse of(RunSummary summary) {
        Map<String, Map<String, Long>> records = new LinkedHashMap<>();
        summary.records().forEach((policy, byOutcome) -> {
            Map<String, Long> counts = new LinkedHashMap<>();
            byOutcome.forEach((outcome, n) -> counts.put(outcome.name(), n));
            records.put(policy.id(), counts);
        });
        return new RunSummaryResponse(summary.startedAt(), records, summary.tenantsVisited(), summary.tenantsHeld(),
                summary.deletionsAdvanced());
    }
}
