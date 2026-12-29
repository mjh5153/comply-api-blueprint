package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.shared.domain.CatalogVersionId;

/** A published catalog version with no stored diff; {@code legacyRules} when it predates carry provenance (RKG-23). */
public record VersionToBackfill(CatalogVersionId id, CatalogVersionId previous, boolean legacyRules) {
}
