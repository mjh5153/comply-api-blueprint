package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/** One scan row. Every change returns a copy with version + 1; the database enforces the same rules (SCAN-15). */
@Implements({"SCAN-15", "FR-10"})
public record Scan(TenantId tenantId, UUID scanId, ScanState status, long version, ScanState resumeStatus,
                   UUID contextVersionId, UUID scopeVersionId, PinnedVersions pinned, ContentHash fingerprint,
                   ContentHash optionsHash, Instant acceptedAt, Instant statusChangedAt, Instant completedAt,
                   String failureCode) {
    private static final Pattern FAILURE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{0,63}$");

    public Scan {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(contextVersionId, "contextVersionId");
        Objects.requireNonNull(scopeVersionId, "scopeVersionId");
        Objects.requireNonNull(pinned, "pinned");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(optionsHash, "optionsHash");
        Objects.requireNonNull(acceptedAt, "acceptedAt");
        Objects.requireNonNull(statusChangedAt, "statusChangedAt");
        acceptedAt = acceptedAt.truncatedTo(ChronoUnit.MICROS);
        statusChangedAt = statusChangedAt.truncatedTo(ChronoUnit.MICROS);
        completedAt = completedAt == null ? null : completedAt.truncatedTo(ChronoUnit.MICROS);
        if ((status == ScanState.FAILED_RETRYABLE) != (resumeStatus != null)) {
            throw new IllegalArgumentException("resumeStatus is set exactly when FAILED_RETRYABLE");
        }
        if ((status == ScanState.COMPLETED) != (completedAt != null)) {
            throw new IllegalArgumentException("completedAt is set exactly when COMPLETED");
        }
        if (failureCode != null && !FAILURE_CODE.matcher(failureCode).matches()) {
            throw new IllegalArgumentException("failureCode must be an upper-case code");
        }
    }

    public static Scan accepted(TenantId tenantId, UUID scanId, UUID contextVersionId, UUID scopeVersionId,
                                PinnedVersions pinned, ContentHash fingerprint, ContentHash optionsHash, Instant at) {
        return new Scan(tenantId, scanId, ScanState.ACCEPTED, 0, null, contextVersionId, scopeVersionId, pinned,
                fingerprint, optionsHash, at, at, null, null);
    }

    /** A move to FAILED_RETRYABLE remembers the status it came from, as {@link #failRetryable} does. */
    public Scan moveTo(ScanState to, Instant at) {
        return change(to, to == ScanState.FAILED_RETRYABLE ? status : null, failureCode, at);
    }

    public Scan failRetryable(String code, Instant at) {
        return change(ScanState.FAILED_RETRYABLE, status, code, at);
    }

    public Scan failPermanent(String code, Instant at) {
        return change(ScanState.FAILED_PERMANENT, null, code, at);
    }

    /** A same-status update that renews the stage lease (working states only). */
    public Scan takeOver(Instant at) {
        return change(status, null, failureCode, at);
    }

    public boolean leaseExpired(Instant now, Duration lease) {
        return !statusChangedAt.plus(lease).isAfter(now);
    }

    /** Lazy expiry (decision 19, 21): only scans that no worker holds expire. */
    public boolean expiredAt(Instant now, Duration expiry) {
        return (status == ScanState.ACCEPTED || status == ScanState.QUEUED || status == ScanState.FAILED_RETRYABLE)
                && !acceptedAt.plus(expiry).isAfter(now);
    }

    /**
     * A working scan whose worker is gone: past the expiry and past the stage lease. Without this a scan whose
     * FAILED_RETRYABLE write failed, or whose worker died, would hold its admission slot forever. A scan inside
     * either bound still belongs to its worker.
     */
    public boolean abandonedAt(Instant now, Duration expiry, Duration stageLease) {
        return status.working() && !acceptedAt.plus(expiry).isAfter(now) && leaseExpired(now, stageLease);
    }

    /** A cancel request nobody finished (its message was lost or dead-lettered) within the stage lease. */
    public boolean staleCancelAt(Instant now, Duration stageLease) {
        return status == ScanState.CANCEL_REQUESTED && leaseExpired(now, stageLease);
    }

    private Scan change(ScanState to, ScanState resume, String code, Instant at) {
        if (!ScanState.allowed(status, to, resumeStatus)) {
            throw new IllegalStateException("scan move not allowed: " + status + " -> " + to);
        }
        return new Scan(tenantId, scanId, to, version + 1, resume, contextVersionId, scopeVersionId, pinned,
                fingerprint, optionsHash, acceptedAt, at, to == ScanState.COMPLETED ? at : null, code);
    }

    /** Ids and state only (OBS-03). */
    @Override
    public String toString() {
        return "Scan[scanId=" + scanId + ", status=" + status + ", version=" + version + "]";
    }
}
