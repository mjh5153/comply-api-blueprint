package io.github.mjh5153.comply.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The scan path's log events on the API side. Only codes, counts and the tenant's keyed reference are logged; the
 * exception is named by its simple class name and never attached (OBS-03). The four metric calls are forwarded to the
 * metrics telemetry given at construction, so one bean serves both; with none given they do nothing.
 */
@Implements({"OBS-03", "DEC-RELAY", "SCAN-12", "GCP-12"})
public final class LoggingScanTelemetry implements ScanTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(LoggingScanTelemetry.class);

    private final TenantRefHasher hasher;
    private final ScanTelemetry metrics;

    public LoggingScanTelemetry(TenantRefHasher hasher) {
        this(hasher, new ScanTelemetry() {
        });
    }

    public LoggingScanTelemetry(TenantRefHasher hasher, ScanTelemetry metrics) {
        this.hasher = hasher;
        this.metrics = metrics;
    }

    @Override
    public void request(String outcome, String reason) {
        metrics.request(outcome, reason);
    }

    @Override
    public void admitted(int tenantActive, int globalActive) {
        metrics.admitted(tenantActive, globalActive);
    }

    @Override
    public void published(String kind, boolean ok) {
        metrics.published(kind, ok);
    }

    @Override
    public void oldestUnpublished(Duration age) {
        metrics.oldestUnpublished(age);
    }

    @Override
    public void accepted(TenantId tenant, UUID scanId) {
        LOG.info("scan accepted",
                kv("event", "scan_accepted"),
                kv("scan_id", scanId.toString()),
                kv("tenant_ref", hasher.refFor(tenant)),
                kv("trace_id", String.valueOf(MDC.get("traceId"))));
    }

    @Override
    public void admissionRefused(TenantId tenant, int tenantActive, int globalActive) {
        LOG.warn("scan admission refused",
                kv("event", "scan.admission.refused"),
                kv("tenant_ref", hasher.refFor(tenant)),
                kv("active_tenant", tenantActive),
                kv("active_global", globalActive));
    }

    @Override
    public void fastPathFailed(UUID eventId, String errorType) {
        LOG.warn("outbox fast path failed",
                kv("event", "outbox.fast_path.failed"),
                kv("event_id", eventId),
                kv("error_type", errorType));
    }

    @Override
    public void drainFailed(String errorType) {
        LOG.warn("outbox drain failed",
                kv("event", "outbox.drain.failed"),
                kv("error_type", errorType));
    }

    @Override
    public void drained(int publishedCount) {
        LOG.info("outbox drained",
                kv("event", "outbox.drain"),
                kv("published_count", publishedCount));
    }
}
