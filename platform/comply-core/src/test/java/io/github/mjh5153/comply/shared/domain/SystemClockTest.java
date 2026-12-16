package io.github.mjh5153.comply.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class SystemClockTest {

    @Test
    @Tag("SEC-06")
    void SEC06_theProductionClockIsUtcAndTicksInWholeMicrosecondsLikePostgres() {
        Clock clock = SystemClock.utc();

        assertThat(clock.getZone()).isEqualTo(ZoneOffset.UTC);
        Instant previous = Instant.MIN;
        for (int i = 0; i < 10_000; i++) {
            Instant now = clock.instant();
            assertThat(now.getNano() % 1_000).as("sub-microsecond nanos in %s", now).isZero();
            assertThat(now).isAfterOrEqualTo(previous);
            previous = now;
        }
        assertThat(Clock.systemUTC().instant()).isCloseTo(clock.instant(), within(1, ChronoUnit.SECONDS));
    }

    @Test
    @Tag("SEC-06")
    void SEC06_theProductionClockAnswersEveryClockMethodNotOnlyInstant() {
        Clock clock = SystemClock.utc();

        long before = System.currentTimeMillis();
        long millis = clock.millis();
        long after = System.currentTimeMillis();
        assertThat(millis).isBetween(before, after);
        assertThat(clock.instant().toEpochMilli()).isCloseTo(System.currentTimeMillis(), within(1_000L));
        assertThat(clock.withZone(ZoneOffset.UTC)).isSameAs(clock);
        Clock paris = clock.withZone(java.time.ZoneId.of("Europe/Paris"));
        assertThat(paris.getZone()).isEqualTo(java.time.ZoneId.of("Europe/Paris"));
        assertThat(paris.instant().getNano() % 1_000).isZero();
        assertThat(paris.millis()).isPositive();
    }
}
