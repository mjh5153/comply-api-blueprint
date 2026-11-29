package io.github.mjh5153.comply.runtime.worker;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The worker's scan log events: ids, codes and the exception's simple class name only, never a message or a cause
 * (OBS-03). Metrics are added with the observability task.
 */
@Implements({"OBS-03"})
final class WorkerScanTelemetry implements ScanTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(WorkerScanTelemetry.class);

    @Override
    public void scanFailed(UUID scanId, String failureReason, String errorType) {
        LOG.warn("scan failed",
                kv("event", "scan.failed"),
                kv("scan_id", scanId),
                kv("failure_reason", failureReason),
                kv("error_type", errorType));
    }
}
