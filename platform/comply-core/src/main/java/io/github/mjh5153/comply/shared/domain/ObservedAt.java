package io.github.mjh5153.comply.shared.domain;

import java.time.Instant;
import java.util.Objects;

/** When a fact was observed in the world (event time), distinct from when we received it. */
public record ObservedAt(KnownOrUnknown<Instant> value) {
    public ObservedAt {
        Objects.requireNonNull(value);
    }

    public static ObservedAt known(Instant instant) {
        return new ObservedAt(new KnownOrUnknown.Known<>(instant));
    }

    public static ObservedAt unknown(String reason) {
        return new ObservedAt(new KnownOrUnknown.Unknown<>(reason));
    }
}
