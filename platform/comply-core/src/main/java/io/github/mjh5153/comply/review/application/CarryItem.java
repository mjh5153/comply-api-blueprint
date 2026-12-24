package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CarryUnit;

/** One unit needing a decision, with the old and new body of its own unit (JSON text, null if absent). */
@Implements({"RKG-08"})
public record CarryItem(CarryUnit unit, String oldBodyJson, String newBodyJson) {
}
