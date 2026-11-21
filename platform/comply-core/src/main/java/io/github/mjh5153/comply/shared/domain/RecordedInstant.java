package io.github.mjh5153.comply.shared.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

/** A system-recorded time (retrieved/processed/received/accepted/evaluated); always known. */
public record RecordedInstant(Instant value) {
    public RecordedInstant {
        Objects.requireNonNull(value, "recorded instant");
    }

    public static RecordedInstant now(Clock clock) {
        return new RecordedInstant(clock.instant());
    }
}
