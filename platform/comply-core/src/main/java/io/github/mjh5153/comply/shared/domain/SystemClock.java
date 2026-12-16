package io.github.mjh5153.comply.shared.domain;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/**
 * The production UTC clock, at PostgreSQL's microsecond precision.
 *
 * <p>On Linux, {@link Clock#systemUTC()} reads nanoseconds, but {@code timestamptz} stores microseconds, so a time
 * kept in memory would differ from the same time read back. Production code takes its clock from here; an
 * ArchUnit rule forbids {@code Clock.systemUTC()} anywhere else.
 *
 * <p>This is not {@code Clock.tick(base, 1 µs)}: in Java 17 {@code TickClock.millis()} divides by the tick in whole
 * milliseconds (0) and throws {@code ArithmeticException}, which broke scheduler auth and tenant sign-in.
 */
public final class SystemClock {

    private static final Clock UTC = new MicrosecondClock(Clock.systemUTC());

    private SystemClock() {
    }

    public static Clock utc() {
        return UTC;
    }

    /**
     * Truncates {@link #instant()} to whole microseconds and reads {@link #millis()} from the base clock. Not
     * {@code Clock.tick(base, 1 µs)}: in Java 17 its {@code millis()} divides by the tick in whole milliseconds (0) and
     * throws {@code ArithmeticException}.
     */
    private static final class MicrosecondClock extends Clock {
        private final Clock base;

        MicrosecondClock(Clock base) {
            this.base = base;
        }

        @Override
        public ZoneId getZone() {
            return base.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return zone.equals(base.getZone()) ? this : new MicrosecondClock(base.withZone(zone));
        }

        @Override
        public long millis() {
            return base.millis();
        }

        @Override
        public Instant instant() {
            return base.instant().truncatedTo(ChronoUnit.MICROS);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof MicrosecondClock that && base.equals(that.base);
        }

        @Override
        public int hashCode() {
            return base.hashCode() ^ 0x4d494352;
        }

        @Override
        public String toString() {
            return "MicrosecondClock[" + base + "]";
        }
    }
}
