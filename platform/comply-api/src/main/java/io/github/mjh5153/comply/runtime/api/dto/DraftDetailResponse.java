package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.read.DraftDetail;
import java.util.List;

@Implements({"RGW-API-02"})
public record DraftDetailResponse(DraftSummaryResponse draft, DecisionResponse latestValidation,
        List<DecisionResponse> history) {
    public static DraftDetailResponse of(DraftDetail d) {
        return new DraftDetailResponse(DraftSummaryResponse.of(d.summary()),
                d.latestValidation() == null ? null : DecisionResponse.of(d.latestValidation()),
                DecisionResponse.list(d.history()));
    }
}
