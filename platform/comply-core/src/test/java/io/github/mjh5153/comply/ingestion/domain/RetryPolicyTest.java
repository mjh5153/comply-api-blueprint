package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"REL-03", "REL-04", "REL-05"})
class RetryPolicyTest {

    @Test
    @Tag("REL-03")
    void REL03_onlyTransientFailuresAreRetriedAndAtMostThreeAttemptsAreMade() {
        RetryPolicy policy = RetryPolicy.standard(new Random(7));
        assertThat(policy.maxAttempts()).isEqualTo(3);
        assertThat(policy.shouldRetry(FailureClass.TRANSIENT, 1)).isTrue();
        assertThat(policy.shouldRetry(FailureClass.TRANSIENT, 2)).isTrue();
        assertThat(policy.shouldRetry(FailureClass.TRANSIENT, 3)).isFalse();
        for (FailureClass other : FailureClass.values()) {
            if (other != FailureClass.TRANSIENT) {
                assertThat(policy.shouldRetry(other, 1)).as(other.name()).isFalse();
            }
        }
        assertThatThrownBy(() -> new RetryPolicy(0, Duration.ofSeconds(1), Duration.ofSeconds(30), new Random(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RetryPolicy(3, Duration.ofSeconds(31), Duration.ofSeconds(30), new Random(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("REL-04")
    void REL04_backoffIsFullJitterExponentialAndCapped() {
        RetryPolicy policy = RetryPolicy.standard(new Random(42));
        for (int retry = 1; retry <= 8; retry++) {
            long ceiling = Math.min(30_000L, 1_000L << (retry - 1));
            Set<Long> seen = new HashSet<>();
            for (int i = 0; i < 500; i++) {
                long millis = policy.backoff(retry, null).toMillis();
                assertThat(millis).as("retry " + retry).isBetween(0L, ceiling);
                seen.add(millis);
            }
            assertThat(seen.size()).as("jitter, retry " + retry).isGreaterThan(50);
        }
        RetryPolicy same = RetryPolicy.standard(new Random(42));
        RetryPolicy again = RetryPolicy.standard(new Random(42));
        assertThat(same.backoff(3, null)).isEqualTo(again.backoff(3, null));
        assertThatThrownBy(() -> policy.backoff(0, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("REL-05")
    void REL05_retryAfterIsAFloorAndParsesSecondsAndHttpDates() {
        RetryPolicy policy = RetryPolicy.standard(new Random(1));
        for (int i = 0; i < 100; i++) {
            assertThat(policy.backoff(1, Duration.ofSeconds(7))).isGreaterThanOrEqualTo(Duration.ofSeconds(7));
        }
        Instant now = Instant.parse("2026-11-22T10:00:00Z");
        assertThat(RetryPolicy.parseRetryAfter("7", now)).contains(Duration.ofSeconds(7));
        assertThat(RetryPolicy.parseRetryAfter(" 120 ", now)).contains(Duration.ofSeconds(120));
        assertThat(RetryPolicy.parseRetryAfter("Sun, 22 Nov 2026 10:00:30 GMT", now)).contains(Duration.ofSeconds(30));
        assertThat(RetryPolicy.parseRetryAfter("Sun, 22 Nov 2026 09:00:00 GMT", now)).contains(Duration.ZERO);
        assertThat(RetryPolicy.parseRetryAfter(null, now)).isEmpty();
        assertThat(RetryPolicy.parseRetryAfter("-5", now)).isEmpty();
        assertThat(RetryPolicy.parseRetryAfter("soon", now)).isEmpty();
    }
}
