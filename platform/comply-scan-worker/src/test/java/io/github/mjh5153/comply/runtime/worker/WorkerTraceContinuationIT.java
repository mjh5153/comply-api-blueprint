package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The worker continues the trace carried by the Pub/Sub traceparent attribute (GCP-12). */
// @SpringBootTest switches tracing off by default; tracing is what is under test.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.tracing.sampling.probability=1.0")
@Import(TestPushAuthenticator.class)
@Implements({"GCP-12"})
class WorkerTraceContinuationIT {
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

    /** Seeds an accepted scan, posts its envelope with these attributes, expects a 2xx and returns the scan id. */
    private UUID deliverWithAttributes(Map<String, String> attributes) {
        Seeded seeded = WorkerTestSupport.acceptedScan(WorkerTestSupport.publishRuleset());
        String body = WorkerTestSupport.envelope(WorkerTestSupport.base64(WorkerTestSupport.payload(seeded.message())),
                attributes);
        int status = WorkerTestSupport.post(http, body, TestPushAuthenticator.HEADER);
        assertThat(status).isBetween(200, 299);
        return seeded.scanId();
    }

    @Test
    @Tag("GCP-12")
    void GCP12_theWorkerContinuesTheTraceFromThePubSubAttributeIntoScanCompleted() throws Exception {
        String trace = "0af7651916cd43dd8448eb211c80319c";
        LogCapture logs = LogCapture.start();
        try {
            UUID scanId = deliverWithAttributes(Map.of("eventType", "scan.requested", "schemaVersion", "1",
                    "traceparent", "00-" + trace + "-b7ad6b7169203331-01"));

            Map<String, Object> completed = completedFor(logs, scanId);
            assertThat(completed.get("trace_id")).isEqualTo(trace);
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("GCP-12")
    void GCP12_anInvalidTraceparentIsIgnoredAndTheScanStillCompletes() throws Exception {
        LogCapture logs = LogCapture.start();
        try {
            UUID scanId = deliverWithAttributes(Map.of("eventType", "scan.requested", "schemaVersion", "1",
                    "traceparent", "not-a-traceparent"));
            Map<String, Object> completed = completedFor(logs, scanId);
            assertThat(completed.get("outcome")).isEqualTo("COMPLETED");
            assertThat(String.valueOf(completed.get("trace_id"))).matches("[0-9a-f]{32}");
        } finally {
            logs.stop();
        }
    }

    private static Map<String, Object> completedFor(LogCapture logs, UUID scanId) {
        List<Map<String, Object>> events = logs.events("scan_completed");
        return events.stream().filter(e -> scanId.toString().equals(e.get("scan_id"))).findFirst().orElseThrow();
    }
}
