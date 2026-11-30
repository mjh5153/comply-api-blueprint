package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.ScanAdapters;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.json.ScanRequestedV1Codec;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import io.github.mjh5153.comply.scan.application.OutboxRelay;
import io.github.mjh5153.comply.scan.application.ScanReplay;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * AC-17 dead-letter rehearsal. Pub/Sub dead-letters a scan.requested after its delivery limit; the operator then replays
 * the scan through the outbox. Locally there is no Pub/Sub, so "dead-lettered" means: accepted, its message never
 * delivered successfully. The replayed message completes the scan once; the dead-lettered original, if it is also
 * pushed again (an operator draining the DLQ subscription), changes nothing.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPushAuthenticator.class)
@Implements({"AC-17"})
class DeadLetterReplayIT {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
    }

    @Autowired
    TestRestTemplate http;

    @Test
    @Tag("AC-17")
    void AC17_aDeadLetteredScanIsReplayedThroughTheOutboxCompletesOnceAndTheReplayIsAudited() throws Exception {
        // 1. An accepted scan with its outbox row, as ScanMeasurementIT seeds one. Its original message is never delivered.
        Seeded seeded = WorkerTestSupport.acceptedScan(WorkerTestSupport.publishRuleset());
        UUID scanId = seeded.scanId();
        String originalMessage = WorkerTestSupport.payload(seeded.message());
        // ScanSeeds writes the scan only; the acceptance transaction would also have written this outbox row.
        WorkerTestSupport.DB.admin().sql("""
                insert into comply.outbox_event (tenant_id, event_id, event_type, schema_version, payload, created_at)
                values (:t, :e, 'scan.requested', 1, cast(:p as jsonb), now())""")
                .param("t", seeded.tenant().value()).param("e", UUID.randomUUID()).param("p", originalMessage).update();

        // 2. The operator replays it as the API does: a ScanReplay over an OutboxRelay on the API login.
        RecordingCommandPublisher publisher = new RecordingCommandPublisher();
        DataSource api = WorkerTestSupport.DB.loginAs("api_rw").dataSource();
        ScanTelemetry quiet = (ScanTelemetry) Proxy.newProxyInstance(ScanTelemetry.class.getClassLoader(),
                new Class<?>[] {ScanTelemetry.class}, (proxy, method, args) -> null);
        OutboxRelay relay = new OutboxRelay(publisher, ScanAdapters.outboxRelayRepository(api),
                ScanAdapters.scanRepository(api), new ScanRequestedV1Codec(new ObjectMapper()), quiet,
                new ScanSettings(Duration.ofHours(1), Duration.ofMinutes(5), 60, Duration.ofDays(7), Set.of(), 100,
                        Duration.ofSeconds(30)),
                "scan-commands", Clock.systemUTC());
        ScanReplay replay = new ScanReplay(relay, ScanAdapters.scanAudit(api), Clock.systemUTC());
        OutboxEvent replayed = TenantContext.callAs(new AuthenticatedPrincipal(seeded.tenant(), "ops-dlq", Set.of()),
                () -> replay.replay(scanId, "ops-dlq"));
        assertThat(replayed.eventId()).isNotNull();

        // 3. The replayed message is delivered once and completes the scan.
        assertThat(publisher.published()).hasSize(1);
        assertThat(push(publisher.published().get(0).messageJson(), 1)).isBetween(200, 299);
        assertThat(state(scanId)).isEqualTo("COMPLETED");
        long resultRows = WorkerTestSupport.count("scan_result", scanId);
        assertThat(resultRows).isPositive();

        // 4. The dead-lettered original, drained from the DLQ subscription at the delivery limit, changes nothing.
        assertThat(push(originalMessage, 5)).isBetween(200, 299);
        assertThat(state(scanId)).isEqualTo("COMPLETED");
        assertThat(WorkerTestSupport.count("scan_result", scanId)).as("the dead-lettered original changes nothing")
                .isEqualTo(resultRows);

        assertThat(WorkerTestSupport.DB.admin().sql("""
                select count(*) from comply.tenant_audit_event
                 where target_ref = :s and action = 'scan.replay' and outcome = 'SUCCEEDED'""")
                .param("s", scanId.toString()).query(Integer.class).single()).isEqualTo(1);
        assertThat(WorkerTestSupport.DB.admin().sql("select count(*) from comply.outbox_event where payload->>'scanId' = :s")
                .param("s", scanId.toString()).query(Integer.class).single()).isEqualTo(2);
    }

    private String state(UUID scanId) {
        return String.valueOf(WorkerTestSupport.scanRow(scanId).get("status"));
    }

    /** Pushes one message the way Pub/Sub does, with its delivery attempt at the root of the envelope. */
    private int push(String messageJson, int deliveryAttempt) throws Exception {
        ObjectNode root = (ObjectNode) WorkerTestSupport.JSON.readTree(WorkerTestSupport.envelope(
                WorkerTestSupport.base64(messageJson), Map.of("eventType", "scan.requested", "schemaVersion", "1")));
        root.put("deliveryAttempt", deliveryAttempt);
        return WorkerTestSupport.post(http, WorkerTestSupport.JSON.writeValueAsString(root),
                TestPushAuthenticator.HEADER);
    }
}
