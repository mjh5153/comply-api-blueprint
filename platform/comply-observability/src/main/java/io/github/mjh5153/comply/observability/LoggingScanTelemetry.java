package io.github.mjh5153.comply.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The scan path's log events on the API side. Only codes, counts and the tenant's keyed reference are logged; the
 * exception is named by its simple class name and never attached (OBS-03). Metrics are added in the observability task.
 */
@Implements({"OBS-03", "DEC-RELAY", "SCAN-12"})
public final class LoggingScanTelemetry implements ScanTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(LoggingScanTelemetry.class);

    private final TenantRefHasher hasher;

    public LoggingScanTelemetry(TenantRefHasher hasher) {
        this.hasher = hasher;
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
