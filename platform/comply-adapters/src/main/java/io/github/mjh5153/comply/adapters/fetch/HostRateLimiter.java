package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A token bucket of size one per host: requests to one host are at least 60 s / maxPerMinute apart (ING-09). Every
 * attempt and every redirect hop takes a token. Returns how long the caller waited.
 */
@Implements({"ING-09"})
public final class HostRateLimiter {
    private final Clock clock;
    private final Sleeper sleeper;
    private final Map<String, Instant> nextSlot = new HashMap<>();

    public HostRateLimiter(Clock clock, Sleeper sleeper) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    public synchronized Duration acquire(String host, int maxPerMinute) throws InterruptedException {
        if (maxPerMinute < 1) {
            throw new IllegalArgumentException("maxPerMinute must be positive");
        }
        Instant now = clock.instant();
        Instant slot = nextSlot.getOrDefault(host, now);
        Duration wait = slot.isAfter(now) ? Duration.between(now, slot) : Duration.ZERO;
        if (!wait.isZero()) {
            sleeper.sleep(wait);
        }
        Instant start = slot.isAfter(now) ? slot : now;
        nextSlot.put(host, start.plus(Duration.ofMinutes(1).dividedBy(maxPerMinute)));
        return wait;
    }
}
