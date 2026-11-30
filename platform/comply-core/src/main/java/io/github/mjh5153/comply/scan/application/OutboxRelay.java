package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.scan.application.port.OutboxRelayRepository;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Publishes a scan's outbox row right after the acceptance transaction commits (the fast path), drains the rows the
 * fast path left behind, and replays a scan on an operator's request. A failure never reaches an accepting caller:
 * the row stays unpublished and the drain publishes it later (DEC-RELAY, SCAN-14, REL-06).
 */
@Implements({"DEC-RELAY", "SCAN-14", "DATA-37", "REL-06", "GCP-12"})
public final class OutboxRelay {
    private final CommandPublisher publisher;
    private final OutboxRelayRepository outbox;
    private final ScanRepository scans;
    private final ScanMessageCodec codec;
    private final ScanTelemetry telemetry;
    private final ScanSettings settings;
    private final String topic;
    private final Clock clock;

    public OutboxRelay(CommandPublisher publisher, OutboxRelayRepository outbox, ScanRepository scans,
                       ScanMessageCodec codec, ScanTelemetry telemetry, ScanSettings settings, String topic,
                       Clock clock) {
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.outbox = Objects.requireNonNull(outbox, "outbox");
        this.scans = Objects.requireNonNull(scans, "scans");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.topic = Objects.requireNonNull(topic, "topic");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Publish, mark the row, then move an ACCEPTED scan to QUEUED. The marking and the move are separate
     * statements, each idempotent; a crash between them leaves a published row with an ACCEPTED scan, which the
     * worker accepts. A scan that is not ACCEPTED (a replay of a QUEUED scan, or one a worker already took) is left
     * as it is.
     */
    public void fastPath(OutboxEvent event, Scan scan) {
        try {
            publisher.publish(topic, event.payloadJson(), attributes(event.eventType(), event.schemaVersion()));
            Instant now = clock.instant();
            outbox.markPublished(event.eventId(), now);
            if (scan.status() == ScanState.ACCEPTED) {
                scans.update(scan.moveTo(ScanState.QUEUED, now), scan.version());
            }
            telemetry.published("fast_path", true);
        } catch (RuntimeException e) {
            telemetry.fastPathFailed(event.eventId(), e.getClass().getSimpleName());
            telemetry.published("fast_path", false);
        }
    }

    /**
     * Publishes unpublished rows older than the drain age, oldest first, across tenants, at most one batch. Each row
     * is published and marked in one transaction on the relay role, so a row is never marked unless it was published.
     * The first failure ends the drain: the rest wait for the next call. The drain never touches a scan row.
     */
    public DrainReport drain() {
        int published = 0;
        int failed = 0;
        for (int i = 0; i < settings.relayBatch(); i++) {
            try {
                var sent = outbox.publishOldest(settings.drainAge(), clock.instant(), event -> publisher.publish(
                        topic, event.payloadJson(), attributes(event.eventType(), event.schemaVersion(),
                                event.traceparent())));
                if (sent.isEmpty()) {
                    break;
                }
                published++;
                telemetry.published("drain", true);
            } catch (RuntimeException e) {
                failed++;
                telemetry.drainFailed(e.getClass().getSimpleName());
                telemetry.published("drain", false);
                break;
            }
        }
        try {
            telemetry.oldestUnpublished(outbox.oldestUnpublishedAge(clock.instant()).orElse(Duration.ZERO));
        } catch (RuntimeException e) {
            // The gauge keeps its last value; the report of this drain is still returned.
        }
        telemetry.drained(published);
        return new DrainReport(published, failed);
    }

    /**
     * Runs in the target tenant. A fresh outbox row with a new event id and the same payload as the original
     * acceptance, published through the fast path (REL-06). Terminal scans cannot be replayed.
     */
    public OutboxEvent replay(UUID scanId) {
        Scan scan = scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        if (scan.status().terminal()) {
            throw new ScanException(ScanError.SCAN_TERMINAL);
        }
        OutboxEvent event = new OutboxEvent(TenantContext.requireCurrent().tenantId(), UUID.randomUUID(),
                ScanRequested.EVENT_TYPE, ScanRequested.SCHEMA_VERSION,
                codec.encode(new ScanRequested(ScanRequested.SCHEMA_VERSION, scan.scanId(), scan.tenantId(),
                        scan.fingerprint())), clock.instant());
        scans.insertOutbox(event);
        fastPath(event, scan);
        return event;
    }

    private static Map<String, String> attributes(String eventType, int schemaVersion) {
        return Map.of("eventType", eventType, "schemaVersion", Integer.toString(schemaVersion));
    }

    private static Map<String, String> attributes(String eventType, int schemaVersion, String traceparent) {
        if (traceparent == null) {
            return attributes(eventType, schemaVersion);
        }
        return Map.of("eventType", eventType, "schemaVersion", Integer.toString(schemaVersion),
                "traceparent", traceparent);
    }
}
