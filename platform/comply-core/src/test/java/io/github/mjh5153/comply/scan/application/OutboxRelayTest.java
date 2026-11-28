package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CATALOG;
import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static io.github.mjh5153.comply.scan.application.ScanFakes.NOW;
import static io.github.mjh5153.comply.scan.application.ScanFakes.RULESET;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-RELAY", "SCAN-14"})
class OutboxRelayTest {
    private static final String TOPIC = "comply-scan-commands";
    private static final String PAYLOAD = "{\"schemaVersion\":1,\"scanId\":\"x\"}";

    private final ScanFakes.RecordingPublisher publisher = new ScanFakes.RecordingPublisher();
    private final ScanFakes.InMemoryRelayRepository outbox = new ScanFakes.InMemoryRelayRepository();
    private final ScanFakes.InMemoryScanRepository scans = new ScanFakes.InMemoryScanRepository();
    private final ScanFakes.RecordingTelemetry telemetry = new ScanFakes.RecordingTelemetry();
    private final OutboxRelay relay = new OutboxRelay(publisher, outbox, scans, telemetry,
            ScanFakes.settings(java.util.Set.of()), TOPIC, CLOCK);

    private Scan acceptedScan() {
        Scan scan = Scan.accepted(TENANT_A, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CATALOG, RULESET, "engine/1", null, null, null), ScanFakes.hash("fingerprint"),
                ScanOptions.none().hash(), NOW.minusSeconds(1));
        scans.rows.put(scan.scanId(), scan);
        return scan;
    }

    private static OutboxEvent eventFor() {
        return new OutboxEvent(TENANT_A, UUID.randomUUID(), "scan.requested", 1, PAYLOAD, NOW.minusSeconds(1));
    }

    @Test
    @Tag("DEC-RELAY")
    @Tag("SCAN-14")
    void DECRELAY_SCAN14_theFastPathPublishesAndMarksTheRow() {
        Scan scan = acceptedScan();
        OutboxEvent event = eventFor();

        relay.fastPath(event, scan);

        assertThat(publisher.published).hasSize(1);
        ScanFakes.RecordingPublisher.Published sent = publisher.published.get(0);
        assertThat(sent.topic()).isEqualTo(TOPIC);
        assertThat(sent.messageJson()).isEqualTo(PAYLOAD);
        assertThat(sent.attributes()).isEqualTo(Map.of("eventType", "scan.requested", "schemaVersion", "1"));
        assertThat(outbox.published).containsEntry(event.eventId(), NOW);
        assertThat(scans.rows.get(scan.scanId()).status()).isEqualTo(ScanState.QUEUED);
        assertThat(scans.rows.get(scan.scanId()).version()).isEqualTo(scan.version() + 1);
        assertThat(telemetry.published).containsExactly("fast_path:true");

        publisher.failNext = 1;
        Scan other = acceptedScan();
        OutboxEvent otherEvent = eventFor();
        relay.fastPath(otherEvent, other);

        assertThat(publisher.published).as("the failed attempt published nothing").hasSize(1);
        assertThat(outbox.published).doesNotContainKey(otherEvent.eventId());
        assertThat(scans.rows.get(other.scanId()).status()).isEqualTo(ScanState.ACCEPTED);
        assertThat(telemetry.published).containsExactly("fast_path:true", "fast_path:false");
        assertThat(telemetry.fastPathFailures).containsExactly(otherEvent.eventId() + ":IllegalStateException");

        Scan moved = acceptedScan();
        OutboxEvent movedEvent = eventFor();
        Scan ahead = moved.moveTo(ScanState.QUEUED, NOW).moveTo(ScanState.EVALUATING, NOW);
        scans.rows.put(moved.scanId(), ahead);
        relay.fastPath(movedEvent, moved);

        assertThat(outbox.published).as("the row is marked even when the scan moved on").containsKey(movedEvent.eventId());
        assertThat(scans.rows.get(moved.scanId())).isEqualTo(ahead);
        assertThat(telemetry.published).containsExactly("fast_path:true", "fast_path:false", "fast_path:true");
    }
}
