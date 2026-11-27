package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

@Implements({"AGT-12"})
public record UnitImpact(String locator, ImpactClass impact) {
    public UnitImpact {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(impact, "impact");
    }
}
