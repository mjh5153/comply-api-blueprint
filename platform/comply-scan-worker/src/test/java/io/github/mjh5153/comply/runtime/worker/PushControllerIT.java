package io.github.mjh5153.comply.runtime.worker;

import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.envelope;
import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.payload;
import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.post;
import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.push;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestPushAuthenticator.class)
@ExtendWith(OutputCaptureExtension.class)
class PushControllerIT {
    static Published published;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @BeforeAll
    static void publish() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
        published = WorkerTestSupport.publishRuleset();
    }

    @AfterEach
    void leaveNothingActive() {
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    Environment env;

    @Test
    @Tag("REL-06")
    void REL06_aPoisonMessageIsRefusedWith400AndNeverActedOn(CapturedOutput output) {
        Seeded seeded = WorkerTestSupport.queuedScan(published);
        long before = WorkerTestSupport.version(seeded.scanId());
        Map<String, String> good = Map.of("eventType", "scan.requested", "schemaVersion", "1");
        String marker = "POISON-MARKER-7f3a91";
        String wrongFingerprint = ScanSeeds.randomHash();
        ScanRequested otherFingerprint = new ScanRequested(1, seeded.scanId(), seeded.tenant(),
                ContentHash.parse(wrongFingerprint));
        String futureMajor = payload(seeded.message()).replace("\"schemaVersion\":1", "\"schemaVersion\":2");

        Map<String, String> poisons = new java.util.LinkedHashMap<>();
        poisons.put("invalid base64", envelope("!!!" + marker + "!!!", good));
        poisons.put("data that is not JSON", envelope(WorkerTestSupport.base64(marker), good));
        poisons.put("schemaVersion 2 in the payload", envelope(WorkerTestSupport.base64(futureMajor), good));
        poisons.put("schemaVersion 2 attribute", envelope(WorkerTestSupport.base64(payload(seeded.message())),
                Map.of("eventType", "scan.requested", "schemaVersion", "2")));
        poisons.put("another event type", envelope(WorkerTestSupport.base64(payload(seeded.message())),
                Map.of("eventType", "other.event", "schemaVersion", "1")));
        poisons.put("no attributes", envelope(WorkerTestSupport.base64(payload(seeded.message())), Map.of()));
        poisons.put("a fingerprint that is not the scan's", envelope(otherFingerprint));
        poisons.put("an envelope that is not JSON", marker);
        poisons.put("an envelope without a message", "{\"subscription\":\"s\"}");
        poisons.put("an empty object", "{}");

        for (Map.Entry<String, String> poison : poisons.entrySet()) {
            assertThat(post(http, poison.getValue(), TestPushAuthenticator.HEADER)).as(poison.getKey()).isEqualTo(400);
        }
        assertThat(post(http, envelope(seeded.message()), null)).as("no bearer").isEqualTo(403);
        assertThat(post(http, envelope(seeded.message()), "Bearer wrong")).as("wrong bearer").isEqualTo(403);
        assertThat(post(http, envelope(seeded.message()), "test-push")).as("no scheme").isEqualTo(403);

        Map<String, Object> row = WorkerTestSupport.scanRow(seeded.scanId());
        assertThat(row.get("status")).isEqualTo("QUEUED");
        assertThat(row.get("version")).isEqualTo(before);
        assertThat(WorkerTestSupport.count("scan_result", seeded.scanId())).isZero();
        assertThat(output.getAll()).doesNotContain(marker).doesNotContain(seeded.tenant().value().toString())
                .doesNotContain(wrongFingerprint);
    }

    @Test
    @Tag("REL-10")
    @Tag("TF-09")
    void REL10_TF09_oneScanPerRequestAndGracefulShutdownIsConfigured() {
        Seeded first = WorkerTestSupport.queuedScan(published);
        Seeded second = WorkerTestSupport.queuedScan(published);
        long secondBefore = WorkerTestSupport.version(second.scanId());

        assertThat(push(http, first.message())).isEqualTo(204);

        assertThat(WorkerTestSupport.scanRow(first.scanId()).get("status")).isEqualTo("COMPLETED");
        assertThat(WorkerTestSupport.count("scan_result", first.scanId())).isEqualTo(1);
        assertThat(WorkerTestSupport.count("applicability_result", first.scanId())).isEqualTo(2);
        Map<String, Object> untouched = WorkerTestSupport.scanRow(second.scanId());
        assertThat(untouched.get("status")).isEqualTo("QUEUED");
        assertThat(untouched.get("version")).isEqualTo(secondBefore);

        long completedVersion = WorkerTestSupport.version(first.scanId());
        assertThat(push(http, first.message())).as("redelivery").isEqualTo(204);
        assertThat(WorkerTestSupport.version(first.scanId())).isEqualTo(completedVersion);
        assertThat(WorkerTestSupport.count("scan_result", first.scanId())).isEqualTo(1);

        assertThat(env.getProperty("server.shutdown")).isEqualTo("graceful");
        assertThat(env.getProperty("spring.lifecycle.timeout-per-shutdown-phase")).isEqualTo("25s");
        assertThat(env.getProperty("server.tomcat.threads.max", Integer.class)).isEqualTo(8);
    }
}
