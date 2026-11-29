package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.time.Duration;
import java.time.Instant;

/** Everything the repository needs to accept a scan in one transaction (SCAN-13). Top level for ARCH-02. */
@Implements({"SCAN-12", "SCAN-13", "SCAN-15"})
public record AcceptCommand(Scan scan, String idempotencyKey, ContentHash requestHash, OutboxEvent event,
                            Duration expiry, Duration stageLease, Instant now) {
}
