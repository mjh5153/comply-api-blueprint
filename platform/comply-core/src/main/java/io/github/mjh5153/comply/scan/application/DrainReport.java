package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;

/** What one drain did: rows published, and failures (at most one: a failure ends the drain). */
@Implements({"DEC-RELAY", "DATA-37"})
public record DrainReport(int published, int failed) {
    public DrainReport {
        if (published < 0 || failed < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
    }
}
