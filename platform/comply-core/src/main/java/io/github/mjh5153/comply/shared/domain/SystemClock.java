package io.github.mjh5153.comply.shared.domain;

import java.time.Clock;
import java.time.Duration;

/**
 * The production UTC clock, at PostgreSQL's microsecond precision.
 *
 * <p>On Linux, {@link Clock#systemUTC()} reads nanoseconds, but {@code timestamptz} stores microseconds, so a time
 * kept in memory would differ from the same time read back. Production code takes its clock from here; an
 * ArchUnit rule forbids {@code Clock.systemUTC()} anywhere else.
 */
public final class SystemClock {

    private static final Duration MICROSECOND = Duration.ofNanos(1_000);

    private SystemClock() {
    }

    public static Clock utc() {
        return Clock.tick(Clock.systemUTC(), MICROSECOND);
    }
}
