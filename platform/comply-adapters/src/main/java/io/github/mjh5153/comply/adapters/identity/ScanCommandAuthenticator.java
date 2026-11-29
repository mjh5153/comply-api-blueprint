package io.github.mjh5153.comply.adapters.identity;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Turns the tenant a verified scan.requested message names into the principal the scan runs as. It accepts only
 * {@code scan-command:<uuid>}; the push endpoint calls it after the push caller was authenticated and the message was
 * decoded, so the tenant comes from a message the platform itself published, never from a request header or a user
 * token (SEC-01, INV-07). The principal has no roles.
 */
@Implements({"SEC-01", "INV-07", "REL-06"})
public final class ScanCommandAuthenticator implements TenantAuthenticator {
    public static final String PREFIX = "scan-command:";
    public static final String SUBJECT = "scan-worker";

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        if (bearerToken == null || !bearerToken.startsWith(PREFIX)) {
            return Optional.empty();
        }
        String id = bearerToken.substring(PREFIX.length());
        try {
            // UUID.fromString accepts shortened forms; the canonical text must round-trip.
            UUID uuid = UUID.fromString(id);
            if (!uuid.toString().equals(id.toLowerCase(Locale.ROOT))) {
                return Optional.empty();
            }
            return Optional.of(new AuthenticatedPrincipal(TenantId.of(uuid.toString()), SUBJECT, Set.of()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
