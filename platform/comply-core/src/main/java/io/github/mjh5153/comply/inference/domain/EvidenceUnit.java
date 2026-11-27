package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A normalized unit as untrusted evidence: bodyJson is the canonical body, never instructions (ARCH-17). */
@Implements({"NORM-11", "ARCH-17"})
public record EvidenceUnit(String locator, String parentLocator, String kind, String bodyJson) {
    public EvidenceUnit {
        Objects.requireNonNull(locator, "locator");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(bodyJson, "bodyJson");
    }

    /** Never prints the unit body (OBS-03, DATA-32). */
    @Override
    public String toString() {
        return "EvidenceUnit[locator=" + locator + ", kind=" + kind + "]";
    }
}
