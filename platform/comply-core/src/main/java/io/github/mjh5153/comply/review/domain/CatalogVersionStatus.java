package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Append-only status rows for a catalog version; the version row itself never changes (INV-01). */
@Implements({"INV-01", "ING-19"})
public enum CatalogVersionStatus {
    PUBLISHED,
    SUPERSEDED
}
