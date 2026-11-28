package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Turns the tenant an operator named for a replay into the principal the replay runs as. It accepts only
 * {@code operator-target:<uuid>} and is not a bean, so the bearer filter never sees it: a request cannot present such a
 * token. The target is a validated UUID only; the operator's own authorization is checked first by
 * {@link ScanOperatorAccess} (SEC-01, INV-07, SCAN-23).
 */
@Implements({"SCAN-23", "SEC-01", "INV-07"})
final class OperatorTargetAuthenticator implements TenantAuthenticator {
    static final String PREFIX = "operator-target:";
    static final String SUBJECT = "scan-operator";

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        if (bearerToken == null || !bearerToken.startsWith(PREFIX)) {
            return Optional.empty();
        }
        String id = bearerToken.substring(PREFIX.length());
        try {
            // UUID.fromString accepts shortened forms; the canonical text must round-trip.
            UUID uuid = UUID.fromString(id);
            if (!uuid.toString().equals(id.toLowerCase(java.util.Locale.ROOT))) {
                return Optional.empty();
            }
            return Optional.of(new AuthenticatedPrincipal(TenantId.of(uuid.toString()), SUBJECT, Set.of()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
