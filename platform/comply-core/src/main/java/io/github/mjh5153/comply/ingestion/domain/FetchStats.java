package io.github.mjh5153.comply.ingestion.domain;

import java.time.Duration;
import java.util.Objects;

/** Counters for one fetch, reported as metrics (OBS-06) whether or not the fetch succeeded. */
public record FetchStats(int attempts, int retries, int rateLimitedWaits, long compressedBytes, Duration duration) {

    public FetchStats {
        if (attempts < 0 || retries < 0 || rateLimitedWaits < 0 || compressedBytes < 0) {
            throw new IllegalArgumentException("fetch counters must not be negative");
        }
        Objects.requireNonNull(duration, "duration");
    }

    public static FetchStats none() {
        return new FetchStats(0, 0, 0, 0, Duration.ZERO);
    }
}
