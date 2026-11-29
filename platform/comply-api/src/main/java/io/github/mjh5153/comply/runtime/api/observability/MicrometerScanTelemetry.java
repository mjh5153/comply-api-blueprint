package io.github.mjh5153.comply.runtime.api.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The API side of the scan metrics: acceptance outcomes (OBS-09), the admission counts (OBS-10) and the outbox publish
 * counters and oldest-unpublished age (OBS-12). Tags are outcome, reason and kind only, never a tenant or an id
 * (OBS-29). The log events are LoggingScanTelemetry's, which forwards the metric calls here. The global active count
 * is read from the admission table at most every ten seconds, so a scrape never costs a query and a failed read keeps
 * the last value.
 */
@Implements({"OBS-09", "OBS-10", "OBS-12"})
public final class MicrometerScanTelemetry implements ScanTelemetry {
    static final Duration ACTIVE_CACHE = Duration.ofSeconds(10);

    private final MeterRegistry registry;
    private final DistributionSummary tenantActive;
    private final AtomicLong oldestUnpublishedSeconds = new AtomicLong();
    private final JdbcClient apiPool;
    private final Object activeLock = new Object();
    private long activeReadAtNanos;
    private boolean activeRead;
    private double activeCount;

    public MicrometerScanTelemetry(MeterRegistry registry, JdbcClient apiPool) {
        this.registry = registry;
        this.apiPool = apiPool;
        this.tenantActive = DistributionSummary.builder("comply.scan.tenant_active")
                .description("Active scans of the tenant at each admission, counting the new scan")
                .register(registry);
        Gauge.builder("comply.scan.active", this, MicrometerScanTelemetry::activeScans)
                .description("Scans in a non-terminal state across the service")
                .register(registry);
        Gauge.builder("comply.outbox.oldest_unpublished_age", oldestUnpublishedSeconds, AtomicLong::doubleValue)
                .baseUnit("seconds")
                .description("Age of the oldest unpublished outbox event at the last drain")
                .register(registry);
    }

    private double activeScans() {
        synchronized (activeLock) {
            long now = System.nanoTime();
            if (!activeRead || now - activeReadAtNanos >= ACTIVE_CACHE.toNanos()) {
                try {
                    activeCount = apiPool.sql("select active_count from comply.scan_admission where singleton")
                            .query(Integer.class).single();
                    activeRead = true;
                } catch (RuntimeException e) {
                    // A scrape must not fail: keep the last value and try again after the cache period.
                }
                activeReadAtNanos = now;
            }
            return activeCount;
        }
    }

    @Override
    public void request(String outcome, String reason) {
        registry.counter("comply.scan.requests", "outcome", outcome, "reason", reason).increment();
    }

    @Override
    public void admitted(int tenantActiveScans, int globalActive) {
        tenantActive.record(tenantActiveScans);
    }

    @Override
    public void published(String kind, boolean ok) {
        registry.counter("comply.outbox.publish", "outcome", ok ? "published" : "failed", "kind", kind).increment();
    }

    @Override
    public void oldestUnpublished(Duration age) {
        oldestUnpublishedSeconds.set(Math.max(0, age.toSeconds()));
    }
}
