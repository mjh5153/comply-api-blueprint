package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ReviewResult;
import java.util.List;

@Implements({"FR-13", "SCAN-07", "RKG-09"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ReviewResponse(String draftId, String state, long version, String outcome, List<String> findings,
                             String catalogVersionId, String rulesetVersionId, String acknowledgment,
                             CarryForwardResponse.Counts carryForward) {
    public static ReviewResponse of(ReviewResult r, String acknowledgment) {
        return new ReviewResponse(r.draftId().toString(), r.state().name(), r.version(), r.outcome().name(),
                r.findings().stream().map(Enum::name).toList(),
                r.catalogVersionId() == null ? null : r.catalogVersionId().value(),
                r.rulesetVersionId() == null ? null : r.rulesetVersionId().value(), acknowledgment,
                CarryForwardResponse.Counts.of(r.carryForward()));
    }
}
