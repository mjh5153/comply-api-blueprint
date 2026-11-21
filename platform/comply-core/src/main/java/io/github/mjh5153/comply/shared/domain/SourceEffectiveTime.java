package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;

/** Legal effect time as stated by the authority; never derived from fetch time (DATA-39). */
@Implements({"DATA-39"})
public record SourceEffectiveTime(KnownOrUnknown<Instant> value) {
    public SourceEffectiveTime {
        Objects.requireNonNull(value);
    }

    public static SourceEffectiveTime known(Instant instant) {
        return new SourceEffectiveTime(new KnownOrUnknown.Known<>(instant));
    }

    public static SourceEffectiveTime unknown(String reason) {
        return new SourceEffectiveTime(new KnownOrUnknown.Unknown<>(reason));
    }
}
