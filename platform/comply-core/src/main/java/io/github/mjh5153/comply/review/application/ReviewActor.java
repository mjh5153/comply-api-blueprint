package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import java.util.Set;

/** An authenticated operator acting on the shared catalog. Built by the API from the principal (SCAN-23). */
@Implements({"SCAN-23", "RGW-API-05"})
public record ReviewActor(String subjectRef, Set<ReviewRole> roles) {
    public ReviewActor {
        if (subjectRef == null || subjectRef.isBlank() || subjectRef.length() > 200) {
            throw new IllegalArgumentException("subjectRef must be 1..200 characters");
        }
        roles = Set.copyOf(roles);
    }

    public void require(ReviewAction action) {
        if (!roles.contains(action.requiredRole())) {
            throw new ReviewException(ReviewErrorCode.MISSING_ROLE);
        }
    }

    /** Reads need a catalog role: a reviewer or a publisher (RGW-API-05). */
    public void requireReader() {
        if (!roles.contains(ReviewRole.CATALOG_REVIEWER) && !roles.contains(ReviewRole.CATALOG_PUBLISHER)) {
            throw new ReviewException(ReviewErrorCode.MISSING_ROLE);
        }
    }

    @Override
    public String toString() {
        return "ReviewActor[roles=" + roles + "]";
    }
}
