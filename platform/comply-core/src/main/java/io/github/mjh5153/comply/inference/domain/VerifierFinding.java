package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

@Implements({"AGT-16"})
public record VerifierFinding(VerifierCode code, String locator) {
    public VerifierFinding {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(locator, "locator");
    }
}
