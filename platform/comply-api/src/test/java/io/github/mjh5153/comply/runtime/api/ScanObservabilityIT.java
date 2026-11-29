package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.observability.ComplyMeterTagGuard;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilterReply;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The API side of the scan metrics (OBS-09, OBS-10, OBS-12): acceptance outcomes, the admission gauges and the outbox
 * counters, read from the registry of the running context. The registry is shared with every other test of this
 * context, so each assertion is a difference against a baseline taken in the same test. The worker's metrics
 * (OBS-11, OBS-13) are asserted in the worker module's ScanWorkerObservabilityIT: the worker depends on this module,
 * so this module cannot see the worker's telemetry class.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"OBS-09", "OBS-10", "OBS-12"})
class ScanObservabilityIT {
    private static final Pattern UUID_SHAPE = Pattern.compile(
            "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    MeterRegistry meters;

    @Autowired
    ScanTelemetry telemetry;

    @Autowired
    RecordingCommandPublisher publisher;

    JdbcClient admin = ApiTestDatabase.DB.admin();

    @BeforeEach
    void baseline() {
        ScanSeeds.retireActiveScans(admin);
        publisher.reset();
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(ApiTestDatabase.DB.admin());
    }

    private double requests(String outcome, String reason) {
        Counter counter = meters.find("comply.scan.requests").tags("outcome", outcome, "reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private DistributionSummary tenantActive() {
        return meters.find("comply.scan.tenant_active").summary();
    }

    private long tenantActiveCount() {
        DistributionSummary summary = tenantActive();
        return summary == null ? 0 : summary.count();
    }

    private double tenantActiveTotal() {
        DistributionSummary summary = tenantActive();
        return summary == null ? 0 : summary.totalAmount();
    }

    private ResponseEntity<String> scan(String token, String context, String scope, String key) {
        return ScanIntake.send(http, HttpMethod.POST, "/v1/scans", token,
                "{\"contextVersionId\":\"" + context + "\",\"scopeVersionId\":\"" + scope + "\"}", key);
    }

    /** A context and scope created through the API; {@code covered} changes the context, so the fingerprint differs. */
    private String[] inputs(String token, boolean covered) throws IOException {
        String observedAt = ContextScopeApiIT.observed();
        String context = "{\"assertions\":["
                + ContextScopeApiIT.assertion("hipaa.covered_entity",
                        "{\"state\":\"KNOWN\",\"value\":" + covered + "}", observedAt)
                + "," + ContextScopeApiIT.assertion("hipaa.entity_type",
                        "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", observedAt) + "]}";
        ResponseEntity<String> ctx = ScanIntake.send(http, HttpMethod.POST, ContextScopeApiIT.CONTEXTS, token, context,
                null);
        assertThat(ctx.getStatusCode().value()).as(ctx.getBody()).isEqualTo(201);
        String contextId = ContextScopeApiIT.id(ctx, "contextVersionId");
        ResponseEntity<String> scope = ScanIntake.send(http, HttpMethod.POST, ContextScopeApiIT.SCOPES, token,
                "{\"contextVersionId\":\"" + contextId + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[]}",
                null);
        assertThat(scope.getStatusCode().value()).as(scope.getBody()).isEqualTo(201);
        return new String[] {contextId, ContextScopeApiIT.id(scope, "scopeVersionId")};
    }

    @Test
    @Tag("OBS-09")
    @Tag("OBS-10")
    void OBS09_OBS10_acceptRejectDedupAndActiveCountsAreRecorded() throws Exception {
        ScanSeeds.Published published = ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}")),
                List.of("nist:ac-1", "nist:ac-2"));
        TenantId tenant = TenantId.of(UUID.randomUUID().toString());
        ApiTestDatabase.DB.seedTenant(tenant, "ACTIVE");
        String token = TestTenantAuthenticator.tokenFor(tenant, "alice");
        // One scan already holds a slot, so the tenant's first accepted scan is its second and the next is refused.
        UUID seededContext = ScanSeeds.context(admin, tenant);
        ScanSeeds.scan(admin, tenant, seededContext, ScanSeeds.scope(admin, tenant, seededContext), published);
        String[] first = inputs(token, true);
        String[] second = inputs(token, false);

        double accepted = requests("accepted", "none");
        double deduplicated = requests("deduplicated", "none");
        double noRuleset = requests("rejected", "no_published_ruleset");
        double limited = requests("rejected", "admission_limit");
        long admissionsSeen = tenantActiveCount();
        double activeSeen = tenantActiveTotal();

        // 409: the published pointer is cleared for one request and put back.
        Map<String, Object> pointer = admin.sql("select catalog_version_id, ruleset_version_id from comply.current_published")
                .query().singleRow();
        admin.sql("""
                update comply.current_published set catalog_version_id = null, ruleset_version_id = null,
                    version = version + 1""").update();
        try {
            ResponseEntity<String> refused = scan(token, first[0], first[1], "key-" + UUID.randomUUID());
            assertThat(refused.getStatusCode().value()).as(refused.getBody()).isEqualTo(409);
        } finally {
            admin.sql("""
                    update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                        version = version + 1""")
                    .param("c", pointer.get("catalog_version_id")).param("r", pointer.get("ruleset_version_id"))
                    .update();
        }
        ResponseEntity<String> accept = scan(token, first[0], first[1], "key-" + UUID.randomUUID());
        assertThat(accept.getStatusCode().value()).as(accept.getBody()).isEqualTo(202);
        ResponseEntity<String> dedup = scan(token, first[0], first[1], "key-" + UUID.randomUUID());
        assertThat(dedup.getStatusCode().value()).as(dedup.getBody()).isEqualTo(200);
        ResponseEntity<String> limit = scan(token, second[0], second[1], "key-" + UUID.randomUUID());
        assertThat(limit.getStatusCode().value()).as(limit.getBody()).isEqualTo(429);

        assertThat(requests("accepted", "none") - accepted).isEqualTo(1);
        assertThat(requests("deduplicated", "none") - deduplicated).isEqualTo(1);
        assertThat(requests("rejected", "no_published_ruleset") - noRuleset).isEqualTo(1);
        assertThat(requests("rejected", "admission_limit") - limited).isEqualTo(1);

        // The global gauge is cached for ten seconds, so allow it to catch up with the table.
        int active = admin.sql("select active_count from comply.scan_admission where singleton")
                .query(Integer.class).single();
        assertThat(active).isEqualTo(2);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            Gauge gauge = meters.find("comply.scan.active").gauge();
            assertThat(gauge).isNotNull();
            assertThat(gauge.value()).isEqualTo(active);
        });

        // Recorded once, at the admission: the tenant then held two active scans (the seeded one and the new one).
        assertThat(tenantActiveCount() - admissionsSeen).isEqualTo(1);
        assertThat(tenantActiveTotal() - activeSeen).isEqualTo(2.0);

        // Only approved tag keys, and no tag value is a tenant or any other UUID.
        ComplyMeterTagGuard guard = new ComplyMeterTagGuard();
        int scanMeters = 0;
        for (Meter meter : meters.getMeters()) {
            if (!meter.getId().getName().startsWith("comply.")) {
                continue;
            }
            scanMeters++;
            assertThat(guard.accept(meter.getId())).as(meter.getId().getName()).isNotEqualTo(MeterFilterReply.DENY);
            for (io.micrometer.core.instrument.Tag tag : meter.getId().getTagsAsIterable()) {
                assertThat(tag.getValue()).as("%s tag %s", meter.getId().getName(), tag.getKey())
                        .isNotEqualTo(tenant.value().toString()).doesNotMatch(UUID_SHAPE);
            }
        }
        assertThat(scanMeters).isGreaterThan(0);
    }

    @Test
    @Tag("OBS-12")
    void OBS12_outboxPublishCountersAndOldestUnpublishedAgeAreRecorded() {
        Counter drainOk = meters.find("comply.outbox.publish").tags("outcome", "published", "kind", "drain").counter();
        double before = drainOk == null ? 0 : drainOk.count();
        double failedBefore = count("comply.outbox.publish", "outcome", "failed", "kind", "fast_path");

        telemetry.published("drain", true);
        telemetry.published("fast_path", false);
        telemetry.oldestUnpublished(Duration.ofSeconds(42));

        assertThat(count("comply.outbox.publish", "outcome", "published", "kind", "drain") - before).isEqualTo(1);
        assertThat(count("comply.outbox.publish", "outcome", "failed", "kind", "fast_path") - failedBefore)
                .isEqualTo(1);
        Gauge age = meters.find("comply.outbox.oldest_unpublished_age").gauge();
        assertThat(age).isNotNull();
        assertThat(age.value()).isEqualTo(42.0);
        telemetry.oldestUnpublished(Duration.ZERO);
        assertThat(age.value()).isZero();
    }

    private double count(String name, String... tags) {
        Counter counter = meters.find(name).tags(tags).counter();
        return counter == null ? 0 : counter.count();
    }
}
