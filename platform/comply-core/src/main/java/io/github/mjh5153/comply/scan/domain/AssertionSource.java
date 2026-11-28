package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;

/** Who made an assertion. Never an authority document: operating facts are not derived from NIST or HIPAA text. */
@Implements({"NG-10", "CTX-01"})
public enum AssertionSource {
    ORGANIZATION,
    THIRD_PARTY_ATTESTATION
}
