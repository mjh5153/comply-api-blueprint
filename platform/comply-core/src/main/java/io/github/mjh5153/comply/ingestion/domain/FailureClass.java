package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;

/** Why a check failed (P2a spec §5). Only TRANSIENT is retried within a run (REL-03). */
@Implements({"REL-03"})
public enum FailureClass {
    TRANSIENT,
    POLICY_REJECTED,
    LIMIT_EXCEEDED,
    UPSTREAM_ERROR,
    STORAGE_ERROR
}
