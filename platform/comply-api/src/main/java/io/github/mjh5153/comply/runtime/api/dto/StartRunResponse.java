package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.RunResult;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The end of one agent run. reason serializes as null, not omitted, when the run staged. outcome tells an empty
 * staged run (NO_PROPOSALS) from one with proposals; impactCounts has all four classes in order (RGW-API-10).
 */
@Implements({"FR-06", "RGW-API-10"})
@JsonInclude(JsonInclude.Include.ALWAYS)
public record StartRunResponse(String runId, String state, String outcome, String reason, List<String> proposalIds,
        Map<String, Integer> impactCounts) {
    public static StartRunResponse of(RunResult r) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        r.impactCounts().forEach((impact, n) -> counts.put(impact.name(), n));
        return new StartRunResponse(r.runId().toString(), r.state().name(), r.outcome().name(),
                r.reason() == null ? null : r.reason().name(),
                r.proposalIds().stream().map(UUID::toString).toList(), counts);
    }
}
