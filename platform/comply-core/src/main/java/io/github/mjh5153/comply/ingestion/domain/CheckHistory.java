package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;

/**
 * What monitoring needs about one request, computed from source_check rows: when the last non-failed check finished
 * (null if never) and how many FAILED checks followed it (OBS-17, OBS-18).
 */
@Implements({"OBS-17", "OBS-18"})
public record CheckHistory(Instant lastNonFailedAt, int consecutiveFailures) {

    public CheckHistory {
        if (consecutiveFailures < 0) {
            throw new IllegalArgumentException("consecutiveFailures must not be negative");
        }
    }

    public boolean staleAt(Instant now, Duration freshnessPolicy) {
        return lastNonFailedAt == null || lastNonFailedAt.plus(freshnessPolicy).isBefore(now);
    }
}
