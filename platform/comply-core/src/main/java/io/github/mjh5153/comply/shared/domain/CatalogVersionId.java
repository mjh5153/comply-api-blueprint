package io.github.mjh5153.comply.shared.domain;

import java.util.Objects;
import java.util.UUID;

public record CatalogVersionId(UUID value) {
    public CatalogVersionId {
        Objects.requireNonNull(value, "catalog version id");
    }

    public static CatalogVersionId of(String value) {
        return new CatalogVersionId(UUID.fromString(value));
    }

    public static CatalogVersionId random() {
        return new CatalogVersionId(UUID.randomUUID());
    }
}
