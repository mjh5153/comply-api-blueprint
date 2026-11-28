package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.scan.application.port.ScanAudit;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/**
 * An operator's replay of one scan, in the tenant the caller has bound: the relay writes and publishes a fresh outbox
 * row, and the outcome, success or refusal, is audited under that tenant (REL-06, SCAN-23, OBS-25).
 */
@Implements({"REL-06", "SCAN-23", "OBS-25"})
public final class ScanReplay {
    public static final String ACTION = "scan.replay";

    private final OutboxRelay relay;
    private final ScanAudit audit;
    private final Clock clock;

    public ScanReplay(OutboxRelay relay, ScanAudit audit, Clock clock) {
        this.relay = Objects.requireNonNull(relay, "relay");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public OutboxEvent replay(UUID scanId, String actorRef) {
        OutboxEvent event;
        try {
            event = relay.replay(scanId);
        } catch (ScanException e) {
            audit.record(ACTION, scanId, actorRef, AuditOutcome.REJECTED, clock.instant());
            throw e;
        }
        audit.record(ACTION, scanId, actorRef, AuditOutcome.SUCCEEDED, clock.instant());
        return event;
    }
}
