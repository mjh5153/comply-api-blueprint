package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.scan.application.port.OutboxRelayRepository;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * Publishes a scan's outbox row right after the acceptance transaction commits (the fast path). A failure never
 * reaches the caller: the row stays unpublished and the drain publishes it later (DEC-RELAY, SCAN-14).
 */
@Implements({"DEC-RELAY", "SCAN-14", "DATA-37"})
public final class OutboxRelay {
    private final CommandPublisher publisher;
    private final OutboxRelayRepository outbox;
    private final ScanRepository scans;
    private final ScanTelemetry telemetry;
    private final ScanSettings settings;
    private final String topic;
    private final Clock clock;

    public OutboxRelay(CommandPublisher publisher, OutboxRelayRepository outbox, ScanRepository scans,
                       ScanTelemetry telemetry, ScanSettings settings, String topic, Clock clock) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.scans = Objects.requireNonNull(scans, "scans");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Publish, mark the row, then move the scan ACCEPTED to QUEUED. The marking and the move are separate
     * statements, each idempotent; a crash between them leaves a published row with an ACCEPTED scan, which the
     * worker accepts.
     */
    public void fastPath(OutboxEvent event, Scan scan) {
        try {
            publisher.publish(topic, event.payloadJson(), Map.of("eventType", event.eventType(),
                    "schemaVersion", Integer.toString(event.schemaVersion())));
            Instant now = clock.instant();
            outbox.markPublished(event.eventId(), now);
            scans.update(scan.moveTo(ScanState.QUEUED, now), scan.version());
            telemetry.published("fast_path", true);
        } catch (RuntimeException e) {
            telemetry.fastPathFailed(event.eventId(), e.getClass().getSimpleName());
            telemetry.published("fast_path", false);
        }
    }
}
