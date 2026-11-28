package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"SCAN-18", "INV-09"})
public enum ApplicabilityStatus {
    APPLICABLE, NOT_APPLICABLE, EXEMPT, OUT_OF_SCOPE, REQUIRES_MORE_INFORMATION, POTENTIALLY_APPLICABLE
}
