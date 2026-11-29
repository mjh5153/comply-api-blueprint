package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.scan.domain.ScanState;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Reads a scan's status and result and requests its cancellation (SCAN-04, SCAN-05, SCAN-06). */
@Implements({"SCAN-04", "SCAN-05", "SCAN-06", "SCAN-15"})
public final class ScanReads {
    private static final int CANCEL_ATTEMPTS = 3;

    private final ScanRepository scans;
    private final ScanResultRepository results;
    private final ScanSettings settings;
    private final Clock clock;

    public ScanReads(ScanRepository scans, ScanResultRepository results, ScanSettings settings, Clock clock) {
        this.scans = Objects.requireNonNull(scans, "scans");
        this.results = Objects.requireNonNull(results, "results");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Lazy expiry: a scan no worker holds past the policy is moved to EXPIRED as it is read, a working scan whose
     * worker is gone (past the expiry and the stage lease) is expired through FAILED_RETRYABLE, and a cancel request
     * nobody finished within the stage lease is finished here. A lost compare-and-set means another writer got there
     * first, so the read just reports what is stored.
     */
    public Scan status(UUID scanId) {
        Scan scan = scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        Instant now = clock.instant();
        if (scan.staleCancelAt(now, settings.stageLease())) {
            scans.update(scan.moveTo(ScanState.CANCELLED, now), scan.version());
            return scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        }
        if (scan.abandonedAt(now, settings.expiry(), settings.stageLease())) {
            Scan retryable = scan.moveTo(ScanState.FAILED_RETRYABLE, now);
            if (scans.update(retryable, scan.version())) {
                scans.update(retryable.moveTo(ScanState.EXPIRED, now), retryable.version());
            }
            return scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        }
        if (scan.expiredAt(now, settings.expiry())) {
            scans.update(scan.moveTo(ScanState.EXPIRED, now), scan.version());
            return scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        }
        return scan;
    }

    public ScanResult result(UUID scanId) {
        Scan scan = scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        if (scan.status() != ScanState.COMPLETED) {
            throw new ScanException(ScanError.RESULT_NOT_READY);
        }
        return results.find(scanId).orElseThrow(() -> new IllegalStateException("completed scan has no result"));
    }

    public Scan cancel(UUID scanId) {
        Scan scan = scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        for (int attempt = 0; attempt < CANCEL_ATTEMPTS; attempt++) {
            if (scan.status().terminal() || scan.status() == ScanState.CANCEL_REQUESTED) {
                return scan;
            }
            if (scans.update(scan.moveTo(ScanState.CANCEL_REQUESTED, clock.instant()), scan.version())) {
                return scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
            }
            scan = scans.find(scanId).orElseThrow(() -> new ScanException(ScanError.SCAN_NOT_FOUND));
        }
        return scan;
    }
}
