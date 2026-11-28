package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/** Scans of the current tenant. accept is one transaction; update is a compare-and-set on the version (SCAN-15). */
@Implements({"SCAN-12", "SCAN-13", "SCAN-15", "REL-11"})
public interface ScanRepository {
    enum Kind { ACCEPTED, REPLAYED, DEDUPLICATED, KEY_REUSED, ADMISSION_LIMIT }

    /** The scan is null for KEY_REUSED and ADMISSION_LIMIT. */
    record AcceptOutcome(Kind kind, Scan scan, int tenantActive, int globalActive) {
    }

    record AcceptCommand(Scan scan, String idempotencyKey, ContentHash requestHash, OutboxEvent event,
                         Duration expiry, Instant now) {
    }

    AcceptOutcome accept(AcceptCommand command);

    Optional<Scan> find(UUID scanId);

    /** False when the stored version is not expectedVersion. */
    boolean update(Scan next, long expectedVersion);
}
