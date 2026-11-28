package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import java.time.Instant;
import java.util.UUID;

/** Appends an audit event about a scan of the current tenant, in its own tenant transaction (DATA-20, OBS-25). */
@Implements({"DATA-20", "OBS-25", "SCAN-23"})
public interface ScanAudit {
    void record(String action, UUID scanId, String actorRef, AuditOutcome outcome, Instant at);
}
