package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** A recorded check plus what monitoring needs: fetch counters, staleness and the failure streak (OBS-17, OBS-18). */
@Implements({"OBS-17", "OBS-18"})
public record CheckReport(SourceCheck check, FetchStats stats, boolean stale, int consecutiveFailures) {

    public CheckReport {
        Objects.requireNonNull(check, "check");
        Objects.requireNonNull(stats, "stats");
        if (consecutiveFailures < 0) {
            throw new IllegalArgumentException("consecutiveFailures must not be negative");
        }
    }
}
