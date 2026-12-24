package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryReason;

/** POST carry-decisions: the unit, the base rule and hash the reviewer read, and a fixed choice and reason. */
@Implements({"RKG-08"})
public record CarryDecisionRequest(String unitLocator, String baseRuleId, String baseHash, CarryChoice decision,
                                   CarryReason reason) {
}
