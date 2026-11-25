package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Map;
import java.util.Objects;

/**
 * One normalized unit. The locator is its exact, stable citation; the tree is kept by parent locator and 1-based
 * sibling ordinal, so prose stays per unit and is never flattened (NORM-01, NORM-06, NORM-08).
 */
@Implements({"NORM-01", "DOM-01"})
public record NormalizedUnit(String locator, String parentLocator, int ordinal, UnitKind kind,
        Map<String, Object> body) {
    public NormalizedUnit {
        if (locator == null || locator.isBlank() || locator.length() > 512) {
            throw new IllegalArgumentException("locator must be 1..512 characters");
        }
        if (locator.equals(parentLocator)) {
            throw new IllegalArgumentException("a unit cannot be its own parent");
        }
        if (ordinal < 1) {
            throw new IllegalArgumentException("ordinal is 1-based");
        }
        Objects.requireNonNull(kind, "kind");
        body = UnitBody.of(Objects.requireNonNull(body, "body"));
    }
}
