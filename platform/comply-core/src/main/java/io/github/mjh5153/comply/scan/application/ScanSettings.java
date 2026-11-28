package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/** The scan path's tunables, from comply.scan.*, comply.context.* and comply.relay.*. */
@Implements({"SCAN-15", "CTX-04"})
public record ScanSettings(Duration expiry, Duration stageLease, int estimatedCompletionSeconds,
                           Duration lateThreshold, Set<String> namedUseCases, int relayBatch, Duration drainAge) {
    public ScanSettings {
        requirePositive(expiry, "expiry");
        requirePositive(stageLease, "stageLease");
        requirePositive(lateThreshold, "lateThreshold");
        requirePositive(drainAge, "drainAge");
        if (estimatedCompletionSeconds < 1) {
            throw new IllegalArgumentException("estimatedCompletionSeconds must be positive");
        }
        if (relayBatch < 1) {
            throw new IllegalArgumentException("relayBatch must be positive");
        }
        namedUseCases = Set.copyOf(Objects.requireNonNull(namedUseCases, "namedUseCases"));
    }

    private static void requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
