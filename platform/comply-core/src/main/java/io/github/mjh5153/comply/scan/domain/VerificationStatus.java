package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"DOM-02"})
public enum VerificationStatus {
    UNVERIFIED,
    SELF_ATTESTED,
    VERIFIED
}
