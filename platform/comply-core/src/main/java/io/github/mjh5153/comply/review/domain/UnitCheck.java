package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** One unit as the validator sees it: citation locators and a precomputed canonical-schema result (decision 9). */
@Implements({"NORM-16"})
public record UnitCheck(String locator, String parentLocator, boolean schemaValid) {
    public UnitCheck {
        Objects.requireNonNull(locator, "locator");
    }
}
