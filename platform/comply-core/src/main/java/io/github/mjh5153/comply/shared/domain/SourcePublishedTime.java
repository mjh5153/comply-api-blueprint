package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;

@Implements({"DATA-39"})
public record SourcePublishedTime(KnownOrUnknown<Instant> value) {
    public SourcePublishedTime {
        Objects.requireNonNull(value);
    }

    public static SourcePublishedTime known(Instant instant) {
        return new SourcePublishedTime(new KnownOrUnknown.Known<>(instant));
    }

    public static SourcePublishedTime unknown(String reason) {
        return new SourcePublishedTime(new KnownOrUnknown.Unknown<>(reason));
    }
}
