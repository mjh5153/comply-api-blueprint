package io.github.mjh5153.comply.runtime.worker;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.ScanMeasurement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * The worker's scan log events: ids, codes and the exception's simple class name only, never a message or a cause
 * (OBS-03). Metrics are added with the observability task.
 */
@Implements({"OBS-03", "FR-14", "OBS-16"})
final class WorkerScanTelemetry implements ScanTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(WorkerScanTelemetry.class);

    private final TenantRefHasher hasher;

    WorkerScanTelemetry(TenantRefHasher hasher) {
        this.hasher = hasher;
    }

    /** Event scan_completed: ids, codes, counts and durations; the tenant only as its keyed reference (FR-14). */
    @Override
    public void terminal(ScanMeasurement m) {
        List<Object> fields = new ArrayList<>(List.of(
                kv("event", "scan_completed"),
                kv("scan_id", m.scanId().toString()),
                kv("tenant_ref", hasher.refFor(m.tenantId())),
                kv("trace_id", String.valueOf(MDC.get("traceId"))),
                kv("outcome", m.outcome().name()),
                kv("duration_ms", m.acceptToTerminal().toMillis()),
                kv("retries", m.retries()),
                kv("billable_tokens", m.billableTokens()),
                kv("cost_micros", m.costMicros()),
                kv("over_budget", m.overBudget())));
        m.catalogAge().ifPresent(age -> fields.add(kv("catalog_age_s", age.toSeconds())));
        LOG.info("scan completed", fields.toArray());
    }

    /** Event scan.measurement.failed: the exception's simple class name only (OBS-03). */
    @Override
    public void measurementFailed(String errorType) {
        LOG.warn("scan measurement failed",
                kv("event", "scan.measurement.failed"),
                kv("error_type", errorType));
    }

    @Override
    public void scanFailed(UUID scanId, String failureReason, String errorType) {
        LOG.warn("scan failed",
                kv("event", "scan.failed"),
                kv("scan_id", scanId),
                kv("failure_reason", failureReason),
                kv("error_type", errorType));
    }
}
