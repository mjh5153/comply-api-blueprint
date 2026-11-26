package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;

/** catalogVersionId is null before the first publication; version starts at 0. */
@Implements({"ING-19", "NORM-19"})
public record CurrentPointer(CatalogVersionId catalogVersionId, long version) {
}
