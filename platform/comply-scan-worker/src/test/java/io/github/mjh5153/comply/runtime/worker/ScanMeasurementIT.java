package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** A completed scan is logged as scan_completed and recorded in the comply.scan.* meters (FR-14, OBS-16). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPushAuthenticator.class)
@Implements({"FR-14", "OBS-16"})
class ScanMeasurementIT {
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

    @Autowired
    MeterRegistry registry;

    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aCompletedScanLogsScanCompletedAndRecordsTheMetersWithoutATenantTag() throws Exception {
        LogCapture logs = LogCapture.start();
        try {
            Seeded seeded = WorkerTestSupport.acceptedScan(WorkerTestSupport.publishRuleset());
            ObjectNode root = (ObjectNode) WorkerTestSupport.JSON.readTree(WorkerTestSupport.envelope(seeded.message()));
            root.put("deliveryAttempt", 2);
            int status = WorkerTestSupport.post(http, WorkerTestSupport.JSON.writeValueAsString(root),
                    TestPushAuthenticator.HEADER);
            assertThat(status).isBetween(200, 299);

            List<Map<String, Object>> events = logs.events("scan_completed");
            assertThat(events).hasSize(1);
            Map<String, Object> e = events.get(0);
            assertThat(e.get("scan_id")).isEqualTo(seeded.scanId().toString());
            assertThat(e.get("outcome")).isEqualTo("COMPLETED");
            assertThat(e.get("retries")).isEqualTo(1);
            assertThat(String.valueOf(e.get("tenant_ref"))).doesNotContain(seeded.tenant().value().toString());
            assertThat(e).containsKeys("duration_ms", "catalog_age_s", "billable_tokens", "cost_micros",
                    "over_budget", "trace_id");
            assertThat(e.get("billable_tokens")).isEqualTo(0L);
            assertThat(registry.find("comply.scan.accept_to_terminal").tag("outcome", "COMPLETED").timer())
                    .isNotNull();
            assertThat(registry.find("comply.scan.cost_micros").summary().count()).isPositive();
            for (String name : List.of("comply.scan.accept_to_terminal", "comply.scan.retries",
                    "comply.scan.catalog_age_seconds", "comply.scan.cost_micros")) {
                registry.find(name).meters().forEach(m -> assertThat(m.getId().getTags())
                        .extracting(io.micrometer.core.instrument.Tag::getKey)
                        .doesNotContain("tenant", "tenant_id", "tenant_ref"));
            }
        } finally {
            logs.stop();
        }
    }
}
