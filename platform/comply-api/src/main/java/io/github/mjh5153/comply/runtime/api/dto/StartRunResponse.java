package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.RunResult;
import java.util.List;
import java.util.UUID;

/** The end of one agent run. reason serializes as null, not omitted, when the run staged. */
@Implements({"FR-06"})
@JsonInclude(JsonInclude.Include.ALWAYS)
public record StartRunResponse(String runId, String state, String reason, List<String> proposalIds) {
    public static StartRunResponse of(RunResult r) {
        return new StartRunResponse(r.runId().toString(), r.state().name(),
                r.reason() == null ? null : r.reason().name(),
                r.proposalIds().stream().map(UUID::toString).toList());
    }
}
