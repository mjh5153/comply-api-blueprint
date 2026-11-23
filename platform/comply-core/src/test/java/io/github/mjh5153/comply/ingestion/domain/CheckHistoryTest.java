package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"OBS-17", "OBS-18"})
class CheckHistoryTest {

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_staleMeansNoNonFailedCheckWithinTheFreshnessPolicy() {
        Instant now = Instant.parse("2026-11-22T08:00:00Z");
        Duration freshness = Duration.ofDays(2);

        assertThat(new CheckHistory(null, 0).staleAt(now, freshness)).as("never checked successfully").isTrue();
        assertThat(new CheckHistory(now.minus(Duration.ofDays(1)), 1).staleAt(now, freshness)).isFalse();
        assertThat(new CheckHistory(now.minus(freshness), 2).staleAt(now, freshness)).as("exactly at the limit")
                .isFalse();
        assertThat(new CheckHistory(now.minus(freshness).minusSeconds(1), 2).staleAt(now, freshness)).isTrue();
        assertThatThrownBy(() -> new CheckHistory(null, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
