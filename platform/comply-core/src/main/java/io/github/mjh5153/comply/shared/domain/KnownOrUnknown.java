package io.github.mjh5153.comply.shared.domain;

import java.util.Objects;

public sealed interface KnownOrUnknown<T> permits KnownOrUnknown.Known, KnownOrUnknown.Unknown {

    record Known<T>(T value) implements KnownOrUnknown<T> {
        public Known {
            Objects.requireNonNull(value, "known value");
        }
    }

    record Unknown<T>(String reason) implements KnownOrUnknown<T> {
        public Unknown {
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("unknown requires a reason");
            }
        }
    }
}
