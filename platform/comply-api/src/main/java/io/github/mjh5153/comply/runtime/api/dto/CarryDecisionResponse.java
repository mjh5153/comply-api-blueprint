package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryDecision;

@Implements({"RKG-08"})
public record CarryDecisionResponse(String decisionId, String unitLocator, String decision, String reason,
                                    String decidedAt) {
    public static CarryDecisionResponse of(CarryDecision d) {
        return new CarryDecisionResponse(d.decisionId().toString(), d.unitLocator(), d.choice().name(),
                d.reason().name(), d.decidedAt().value().toString());
    }
}
