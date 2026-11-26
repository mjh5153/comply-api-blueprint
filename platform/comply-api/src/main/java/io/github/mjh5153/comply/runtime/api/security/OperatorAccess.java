package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Review is an operator action on the shared catalog: only principals of the configured operator tenant act, and only
 * the review roles they hold count. Unset or malformed configuration denies everyone (decision 14).
 */
@Implements({"SCAN-23", "AGT-05"})
public final class OperatorAccess {
    private final Optional<UUID> operatorTenant;

    public OperatorAccess(String configuredTenantId) {
        this.operatorTenant = parse(configuredTenantId);
    }

    private static Optional<UUID> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public ReviewActor actorFor(AuthenticatedPrincipal principal) {
        if (operatorTenant.isEmpty() || !operatorTenant.get().equals(principal.tenantId().value())) {
            throw new ReviewException(ReviewErrorCode.NOT_OPERATOR);
        }
        Set<ReviewRole> roles = EnumSet.noneOf(ReviewRole.class);
        for (ReviewRole role : ReviewRole.values()) {
            if (principal.roles().contains(role.name())) {
                roles.add(role);
            }
        }
        return new ReviewActor(principal.subjectRef(), roles);
    }
}
