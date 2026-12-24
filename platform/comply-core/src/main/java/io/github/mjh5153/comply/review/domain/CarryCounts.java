package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Outcome counts of one plan (publish response, spec §5). */
@Implements({"RKG-09"})
public record CarryCounts(int accepted, int carriedIdentical, int carriedByDecision, int retired, int removedWithUnit) {
}
