package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;

/** How the organization came to know the fact. */
@Implements({"NG-10", "CTX-01"})
public enum AssertionMethod {
    DECLARED,
    DOCUMENT_REVIEW,
    SYSTEM_INVENTORY,
    ATTESTATION
}
