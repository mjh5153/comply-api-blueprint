package io.github.mjh5153.comply.shared.domain;

import java.util.Objects;
import java.util.UUID;

public record ScanId(UUID value) {
    public ScanId {
        Objects.requireNonNull(value, "scan id");
    }

    public static ScanId of(String value) {
        return new ScanId(UUID.fromString(value));
    }

    public static ScanId random() {
        return new ScanId(UUID.randomUUID());
    }
}
