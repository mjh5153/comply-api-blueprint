package io.github.mjh5153.comply.runtime.worker;

import static io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.push;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.ScanAdapters;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.runtime.worker.WorkerTestSupport.Seeded;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestPushAuthenticator.class, ReaderHooks.class})
class ScanWorkerIdempotencyIT {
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
        ReaderHooks.reset();
        ScanSeeds.retireActiveScans(WorkerTestSupport.DB.admin());
    }

    @Autowired
    TestRestTemplate http;

    /** Requests the cancel the way the API does: on the API's own login, as the scan's tenant. */
    private static void cancelAsApi(Seeded seeded) {
        DataSource api = WorkerTestSupport.DB.loginAs("api_rw").dataSource();
        ScanSettings settings = new ScanSettings(Duration.ofHours(1), Duration.ofMinutes(5), 60, Duration.ofDays(7),
                Set.of(), 100, Duration.ofSeconds(30));
        ScanReads reads = new ScanReads(ScanAdapters.scanRepository(api), ScanAdapters.scanResultRepository(api),
                settings, Clock.systemUTC());
        TenantContext.callAs(new AuthenticatedPrincipal(seeded.tenant(), "api-cancel", Set.of()),
                () -> reads.cancel(seeded.scanId()));
    }

    @Test
    @Tag("SCAN-06")
    @Tag("SCAN-16")
    void SCAN06_SCAN16_aCancelRequestedMidScanEndsCancelled() throws Exception {
        Seeded seeded = WorkerTestSupport.queuedScan(published);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ReaderHooks.beforeRules = () -> {
            entered.countDown();
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("the test never released the scan");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted");
            }
        };
        ExecutorService pushes = Executors.newSingleThreadExecutor();
        try {
            Future<Integer> status = pushes.submit(() -> push(http, seeded.message()));
            assertThat(entered.await(30, TimeUnit.SECONDS)).as("the scan reached rules()").isTrue();
            assertThat(WorkerTestSupport.scanRow(seeded.scanId()).get("status")).isEqualTo("EVALUATING");

            cancelAsApi(seeded);
            assertThat(WorkerTestSupport.scanRow(seeded.scanId()).get("status")).isEqualTo("CANCEL_REQUESTED");
            release.countDown();

            assertThat(status.get(30, TimeUnit.SECONDS)).isEqualTo(204);
        } finally {
            release.countDown();
            pushes.shutdownNow();
        }

        assertThat(WorkerTestSupport.scanRow(seeded.scanId()).get("status")).isEqualTo("CANCELLED");
        assertThat(WorkerTestSupport.count("scan_result", seeded.scanId())).isZero();
        assertThat(WorkerTestSupport.count("applicability_result", seeded.scanId())).isZero();
    }

    @Test
    @Tag("NFR-04")
    @Tag("TEST-07")
    @Tag("INV-16")
    void NFR04_TEST07_INV16_duplicateAndOutOfOrderDeliveriesAreSafe() throws Exception {
        Seeded twice = WorkerTestSupport.queuedScan(published);
        assertThat(push(http, twice.message())).isEqualTo(204);
        long completedVersion = WorkerTestSupport.version(twice.scanId());
        assertThat(push(http, twice.message())).isEqualTo(204);
        assertThat(WorkerTestSupport.scanRow(twice.scanId()).get("status")).isEqualTo("COMPLETED");
        assertThat(WorkerTestSupport.version(twice.scanId())).isEqualTo(completedVersion);
        assertThat(WorkerTestSupport.count("scan_result", twice.scanId())).isEqualTo(1);
        assertThat(WorkerTestSupport.count("applicability_result", twice.scanId())).isEqualTo(2);

        // The fast path never ran: the message arrives for a scan still in ACCEPTED.
        Seeded early = WorkerTestSupport.acceptedScan(published);
        assertThat(push(http, early.message())).isEqualTo(204);
        assertThat(WorkerTestSupport.scanRow(early.scanId()).get("status")).isEqualTo("COMPLETED");
        assertThat(WorkerTestSupport.count("scan_result", early.scanId())).isEqualTo(1);

        // A replay carries a fresh Pub/Sub message id and the same payload; after completion it changes nothing.
        long earlyVersion = WorkerTestSupport.version(early.scanId());
        assertThat(push(http, early.message())).isEqualTo(204);
        assertThat(WorkerTestSupport.version(early.scanId())).isEqualTo(earlyVersion);
        assertThat(WorkerTestSupport.count("scan_result", early.scanId())).isEqualTo(1);
        assertThat(WorkerTestSupport.count("applicability_result", early.scanId())).isEqualTo(2);

        // Two pushes of one message at the same moment: exactly one result, and the other is answered 204 or 503.
        Seeded racing = WorkerTestSupport.queuedScan(published);
        CyclicBarrier together = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> answers = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                answers.add(pool.submit(() -> {
                    together.await(30, TimeUnit.SECONDS);
                    return push(http, racing.message());
                }));
            }
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> answer : answers) {
                statuses.add(answer.get(60, TimeUnit.SECONDS));
            }
            assertThat(statuses).allMatch(s -> s == 204 || s == 503).contains(204);
        } finally {
            pool.shutdownNow();
        }
        // The race itself leaves exactly one result; nothing after it is needed to get there.
        assertThat(WorkerTestSupport.scanRow(racing.scanId()).get("status")).isEqualTo("COMPLETED");
        assertThat(WorkerTestSupport.count("scan_result", racing.scanId())).isEqualTo(1);
        assertThat(WorkerTestSupport.count("applicability_result", racing.scanId())).isEqualTo(2);

        // A redelivery after the race is acknowledged and changes nothing.
        long raced = WorkerTestSupport.version(racing.scanId());
        assertThat(push(http, racing.message())).isEqualTo(204);
        assertThat(WorkerTestSupport.version(racing.scanId())).isEqualTo(raced);
        assertThat(WorkerTestSupport.count("scan_result", racing.scanId())).isEqualTo(1);
    }
}
