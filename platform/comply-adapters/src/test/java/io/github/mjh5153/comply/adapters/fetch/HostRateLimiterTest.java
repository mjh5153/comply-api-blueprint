package io.github.mjh5153.comply.adapters.fetch;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-09"})
class HostRateLimiterTest {

    @Test
    @Tag("ING-09")
    void ING09_requestsToOneHostAreSpacedByTheSourceRateAndHostsAreIndependent() throws Exception {
        MutableClock clock = new MutableClock(Instant.parse("2026-11-22T00:00:00Z"));
        List<Duration> slept = new ArrayList<>();
        HostRateLimiter limiter = new HostRateLimiter(clock, d -> {
            slept.add(d);
            clock.advance(d);
        });

        assertThat(limiter.acquire("www.ecfr.gov", 6)).isEqualTo(Duration.ZERO);
        assertThat(limiter.acquire("www.ecfr.gov", 6)).isEqualTo(Duration.ofSeconds(10));
        assertThat(limiter.acquire("raw.githubusercontent.com", 6)).isEqualTo(Duration.ZERO);
        clock.advance(Duration.ofSeconds(30));
        assertThat(limiter.acquire("www.ecfr.gov", 6)).isEqualTo(Duration.ZERO);
        assertThat(limiter.acquire("www.ecfr.gov", 60)).isEqualTo(Duration.ofSeconds(10));
        assertThat(slept).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(10));
    }
}
