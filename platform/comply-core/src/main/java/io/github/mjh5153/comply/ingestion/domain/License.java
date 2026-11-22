package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;

/** Licenses a source may carry. Anything else fails registry loading (NG-04: no restricted or paywalled content). */
@Implements({"NG-04"})
public enum License {
    PUBLIC_DOMAIN_US_GOV
}
