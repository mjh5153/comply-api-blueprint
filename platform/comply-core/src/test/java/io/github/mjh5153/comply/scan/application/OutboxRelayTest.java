package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CATALOG;
import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static io.github.mjh5153.comply.scan.application.ScanFakes.NOW;
import static io.github.mjh5153.comply.scan.application.ScanFakes.RULESET;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Duration;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-RELAY", "SCAN-14", "GCP-12"})
class OutboxRelayTest {
    private static final String TOPIC = "comply-scan-commands";
    private static final String PAYLOAD = "{\"schemaVersion\":1,\"scanId\":\"x\"}";

    private final ScanFakes.RecordingPublisher publisher = new ScanFakes.RecordingPublisher();
    private final ScanFakes.InMemoryRelayRepository outbox = new ScanFakes.InMemoryRelayRepository();
    private final ScanFakes.InMemoryScanRepository scans = new ScanFakes.InMemoryScanRepository();
    private final ScanFakes.RecordingTelemetry telemetry = new ScanFakes.RecordingTelemetry();
    private final OutboxRelay relay = new OutboxRelay(publisher, outbox, scans, new ScanFakes.FakeCodec(),
            telemetry, ScanFakes.settings(java.util.Set.of()), TOPIC, CLOCK);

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

    @Test
    @Tag("GCP-12")
    void GCP12_theDrainSendsTheStoredTraceparentAndNoneWhenTheRowHasNone() {
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        outbox.add(TENANT_A, "{\"n\":1}", NOW.minusSeconds(300), traceparent);
        outbox.add(TENANT_A, "{\"n\":2}", NOW.minusSeconds(200));

        assertThat(relay.drain()).isEqualTo(new DrainReport(2, 0));

        assertThat(publisher.published.get(0).attributes()).isEqualTo(Map.of("eventType", "scan.requested",
                "schemaVersion", "1", "traceparent", traceparent));
        assertThat(publisher.published.get(1).attributes())
                .isEqualTo(Map.of("eventType", "scan.requested", "schemaVersion", "1"));
    }

    @Test
    @Tag("DEC-RELAY")
    @Tag("DATA-37")
    void DECRELAY_DATA37_theDrainPublishesAgedRowsOldestFirstAndStopsAtTheFirstFailure() {
        outbox.add(TENANT_A, "{\"n\":1}", NOW.minusSeconds(300));
        outbox.add(ScanFakes.TENANT_B, "{\"n\":2}", NOW.minusSeconds(200));
        outbox.add(TENANT_A, "{\"n\":3}", NOW.minusSeconds(100));
        outbox.add(TENANT_A, "{\"n\":4}", NOW.minusSeconds(5));

        DrainReport report = relay.drain();

        assertThat(report).isEqualTo(new DrainReport(3, 0));
        assertThat(publisher.published).extracting(ScanFakes.RecordingPublisher.Published::messageJson)
                .containsExactly("{\"n\":1}", "{\"n\":2}", "{\"n\":3}");
        assertThat(publisher.published.get(0).attributes())
                .isEqualTo(Map.of("eventType", "scan.requested", "schemaVersion", "1"));
        assertThat(telemetry.published).containsExactly("drain:true", "drain:true", "drain:true");
        assertThat(telemetry.drains).containsExactly(3);
        assertThat(telemetry.oldest).as("the row too young for the drain is still the oldest unpublished")
                .containsExactly(Duration.ofSeconds(5));
        assertThat(relay.drain()).isEqualTo(new DrainReport(0, 0));

        outbox.add(TENANT_A, "{\"n\":5}", NOW.minusSeconds(90));
        outbox.add(TENANT_A, "{\"n\":6}", NOW.minusSeconds(80));
        publisher.failNext = 1;
        assertThat(relay.drain()).isEqualTo(new DrainReport(0, 1));
        assertThat(telemetry.drainFailures).containsExactly("IllegalStateException");
        assertThat(telemetry.drains).containsExactly(3, 0, 0);
        assertThat(relay.drain()).as("the failed row was not marked, so the next drain sends both")
                .isEqualTo(new DrainReport(2, 0));
    }

    @Test
    @Tag("DEC-RELAY")
    @Tag("DATA-37")
    void DECRELAY_DATA37_aDrainIsBoundedByTheBatchSize() {
        OutboxRelay small = new OutboxRelay(publisher, outbox, scans, new ScanFakes.FakeCodec(), telemetry,
                new ScanSettings(Duration.ofHours(1), Duration.ofMinutes(5), 60, Duration.ofDays(7), Set.of(), 2,
                        Duration.ofSeconds(30)), TOPIC, CLOCK);
        for (int i = 0; i < 5; i++) {
            outbox.add(TENANT_A, "{\"n\":" + i + "}", NOW.minusSeconds(100 - i));
        }

        assertThat(small.drain()).isEqualTo(new DrainReport(2, 0));
        assertThat(small.drain()).isEqualTo(new DrainReport(2, 0));
        assertThat(small.drain()).isEqualTo(new DrainReport(1, 0));
    }

    @Test
    @Tag("REL-06")
    @Tag("SCAN-23")
    void REL06_SCAN23_replayWritesAFreshRowForANonTerminalScanAndRefusesATerminalOne() {
        Scan scan = acceptedScan();
        ScanFakes.RecordingAudit audit = new ScanFakes.RecordingAudit();
        ScanReplay replay = new ScanReplay(relay, audit, CLOCK);
        AuthenticatedPrincipal tenant = new AuthenticatedPrincipal(TENANT_A, "scan-operator", Set.of());

        OutboxEvent first = TenantContext.callAs(tenant, () -> replay.replay(scan.scanId(), "ops-1"));
        OutboxEvent second = TenantContext.callAs(tenant, () -> replay.replay(scan.scanId(), "ops-1"));

        assertThat(second.eventId()).isNotEqualTo(first.eventId());
        assertThat(first.payloadJson()).isEqualTo(second.payloadJson()).contains(scan.scanId().toString());
        assertThat(scans.inserted).extracting(OutboxEvent::eventId).containsExactly(first.eventId(), second.eventId());
        assertThat(publisher.published).hasSize(2);
        assertThat(outbox.published).containsKeys(first.eventId(), second.eventId());
        assertThat(scans.rows.get(scan.scanId()).status()).as("an ACCEPTED scan is queued by the first replay")
                .isEqualTo(ScanState.QUEUED);
        assertThat(scans.rows.get(scan.scanId()).version()).as("the second replay leaves a QUEUED scan alone")
                .isEqualTo(scan.version() + 1);
        assertThat(audit.events).containsExactly(
                "scan.replay:" + scan.scanId() + ":ops-1:" + AuditOutcome.SUCCEEDED,
                "scan.replay:" + scan.scanId() + ":ops-1:" + AuditOutcome.SUCCEEDED);

        Scan done = acceptedScan();
        scans.rows.put(done.scanId(), done.moveTo(ScanState.CANCEL_REQUESTED, NOW).moveTo(ScanState.CANCELLED, NOW));
        assertThatThrownBy(() -> TenantContext.callAs(tenant, () -> replay.replay(done.scanId(), "ops-1")))
                .isInstanceOfSatisfying(ScanException.class, e -> assertThat(e.error()).isEqualTo(ScanError.SCAN_TERMINAL));
        UUID unknown = UUID.randomUUID();
        assertThatThrownBy(() -> TenantContext.callAs(tenant, () -> replay.replay(unknown, "ops-1")))
                .isInstanceOfSatisfying(ScanException.class, e -> assertThat(e.error()).isEqualTo(ScanError.SCAN_NOT_FOUND));
        assertThat(scans.inserted).as("a refused replay writes no row").hasSize(2);
        assertThat(audit.events).hasSize(4).endsWith(
                "scan.replay:" + done.scanId() + ":ops-1:" + AuditOutcome.REJECTED,
                "scan.replay:" + unknown + ":ops-1:" + AuditOutcome.REJECTED);
    }
}
