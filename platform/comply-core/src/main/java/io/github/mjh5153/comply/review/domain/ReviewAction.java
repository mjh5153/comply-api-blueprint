package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"SCAN-23", "DATA-18", "DATA-17", "RKG-08"})
public enum ReviewAction {
    VALIDATE(ReviewRole.CATALOG_REVIEWER),
    APPROVE(ReviewRole.CATALOG_REVIEWER),
    REJECT(ReviewRole.CATALOG_REVIEWER),
    PUBLISH(ReviewRole.CATALOG_PUBLISHER),
    ACCEPT_PROPOSAL(ReviewRole.CATALOG_REVIEWER),
    REJECT_PROPOSAL(ReviewRole.CATALOG_REVIEWER),
    DECIDE_CARRY(ReviewRole.CATALOG_REVIEWER);

    private final ReviewRole requiredRole;

    ReviewAction(ReviewRole requiredRole) {
        this.requiredRole = requiredRole;
    }

    public ReviewRole requiredRole() {
        return requiredRole;
    }

    /** True for the two actions whose subject is one rule proposal (DATA-17). */
    public boolean onProposal() {
        return this == ACCEPT_PROPOSAL || this == REJECT_PROPOSAL;
    }
}
