package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

/** Fixed workflow error codes (spec §6). HTTP statuses are mapped in the API only. */
@Implements({"SCAN-23", "AC-06", "RKG-08", "RKG-22"})
public enum ReviewErrorCode {
    NOT_OPERATOR,
    MISSING_ROLE,
    SEPARATION_OF_DUTIES,
    DRAFT_NOT_FOUND,
    ILLEGAL_TRANSITION,
    CONCURRENT_UPDATE,
    PUBLICATION_CONFLICT,
    UNAVAILABLE,
    PROPOSAL_NOT_FOUND,
    FEATURE_DISABLED,
    CARRY_NOT_PENDING,
    CARRY_BASE_CHANGED,
    DIFF_NOT_FOUND
}
