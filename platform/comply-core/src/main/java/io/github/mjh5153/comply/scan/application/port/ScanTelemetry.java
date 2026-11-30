package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanMeasurement;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Duration;
import java.util.UUID;

/**
 * What the scan path reports: counters, gauges and structured log events. Every method is a no-op by default; an
 * adapter overrides what it records. Arguments are codes, counts and ids only (OBS-03); the adapter turns a tenant
 * into its keyed reference before logging.
 */
@Implements({"OBS-03", "DEC-RELAY", "FR-14", "GCP-12"})
public interface ScanTelemetry {
    default void request(String outcome, String reason) {
    }

    default void admitted(int tenantActive, int globalActive) {
    }

    default void published(String kind, boolean ok) {
    }

    default void oldestUnpublished(Duration age) {
    }

    default void delivery(String outcome) {
    }

    default void stage(String stage, Duration took) {
    }

    default void results(ScanResult result) {
    }

    /** Event scan.admission.refused: the tenant is logged only as its keyed reference. */
    default void admissionRefused(TenantId tenant, int tenantActive, int globalActive) {
    }

    /** A new scan was accepted (not deduplicated); the log event that opens the scan's trace (GCP-12). */
    default void accepted(TenantId tenant, UUID scanId) {
    }

    /** Event outbox.fast_path.failed: the event id and the exception's simple class name. */
    default void fastPathFailed(UUID eventId, String errorType) {
    }

    /** Event outbox.drain.failed: the exception's simple class name only. */
    default void drainFailed(String errorType) {
    }

    /** Event outbox.drain: how many rows one drain published. */
    default void drained(int publishedCount) {
    }

    /**
     * Event scan.failed: the scan id, the failure code (such as DB_UNAVAILABLE or PINNED_VERSION_MISSING) and the
     * exception's simple class name. Never a message or a cause (OBS-03).
     */
    default void scanFailed(UUID scanId, String failureReason, String errorType) {
    }

    /** A scan reached a terminal state through the worker (FR-14). */
    default void terminal(ScanMeasurement measurement) {
    }

    /**
     * Measuring a terminal scan failed; the scan itself is unaffected. Only the exception's simple class name is
     * passed, never a message or a cause (OBS-03).
     */
    default void measurementFailed(String errorType) {
    }
}
