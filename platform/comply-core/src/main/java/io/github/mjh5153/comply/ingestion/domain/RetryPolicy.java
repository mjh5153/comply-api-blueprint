package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;

/**
 * At most {@code maxAttempts} attempts, only for TRANSIENT failures (REL-03). The wait before retry n is uniform in
 * [0, min(cap, base * 2^(n-1))] ("full jitter", REL-04), and a server's Retry-After is a floor on it (REL-05). The
 * caller keeps every wait inside the fetch's total time budget.
 */
@Implements({"REL-03", "REL-04", "REL-05"})
public final class RetryPolicy {
    private final int maxAttempts;
    private final Duration base;
    private final Duration cap;
    private final Random random;

    public RetryPolicy(int maxAttempts, Duration base, Duration cap, Random random) {
        if (maxAttempts < 1 || maxAttempts > 10) {
            throw new IllegalArgumentException("maxAttempts must be between 1 and 10");
        }
        if (base == null || base.isNegative() || base.isZero() || cap == null || cap.compareTo(base) < 0) {
            throw new IllegalArgumentException("base must be positive and cap at least base");
        }
        this.maxAttempts = maxAttempts;
        this.base = base;
        this.cap = cap;
        this.random = Objects.requireNonNull(random, "random");
    }

    public static RetryPolicy standard(Random random) {
        return new RetryPolicy(3, Duration.ofSeconds(1), Duration.ofSeconds(30), random);
    }

    public int maxAttempts() {
        return maxAttempts;
    }

    public boolean shouldRetry(FailureClass failure, int attemptsMade) {
        return failure == FailureClass.TRANSIENT && attemptsMade < maxAttempts;
    }

    public Duration backoff(int retryNumber, Duration retryAfter) {
        if (retryNumber < 1) {
            throw new IllegalArgumentException("retryNumber starts at 1");
        }
        long exponential = base.toMillis() << Math.min(retryNumber - 1, 20);
        long ceiling = Math.min(cap.toMillis(), exponential);
        Duration jittered = Duration.ofMillis((long) (random.nextDouble() * (ceiling + 1)));
        if (retryAfter != null && retryAfter.compareTo(jittered) > 0) {
            return retryAfter;
        }
        return jittered;
    }

    /** Delta-seconds or an HTTP date; a date in the past means "now". Anything else is ignored. */
    public static Optional<Duration> parseRetryAfter(String header, Instant now) {
        if (header == null) {
            return Optional.empty();
        }
        String value = header.trim();
        if (value.matches("^[0-9]{1,9}$")) {
            return Optional.of(Duration.ofSeconds(Long.parseLong(value)));
        }
        try {
            Instant at = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return Optional.of(at.isAfter(now) ? Duration.between(now, at) : Duration.ZERO);
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
