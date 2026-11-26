package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;

@Implements({"SCAN-23", "DATA-18"})
public enum ReviewAction {
    VALIDATE(ReviewRole.CATALOG_REVIEWER),
    APPROVE(ReviewRole.CATALOG_REVIEWER),
    REJECT(ReviewRole.CATALOG_REVIEWER),
    PUBLISH(ReviewRole.CATALOG_PUBLISHER);

    private final ReviewRole requiredRole;

    ReviewAction(ReviewRole requiredRole) {
        this.requiredRole = requiredRole;
    }

    public ReviewRole requiredRole() {
        return requiredRole;
    }
}
