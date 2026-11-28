package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.Scan;

/**
 * The result of one acceptance transaction. The scan is null for KEY_REUSED and ADMISSION_LIMIT. Top level, not nested
 * in the port, because ARCH-02 keeps everything in a port package an interface.
 */
@Implements({"SCAN-12", "REL-11"})
public record AcceptOutcome(Kind kind, Scan scan, int tenantActive, int globalActive) {
    public enum Kind { ACCEPTED, REPLAYED, DEDUPLICATED, KEY_REUSED, ADMISSION_LIMIT }
}
