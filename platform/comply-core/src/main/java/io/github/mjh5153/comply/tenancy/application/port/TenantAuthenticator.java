package io.github.mjh5153.comply.tenancy.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;

/**
 * Validates a bearer token (signature, issuer, audience, expiry) and maps the tenant claim.
 *
 * <p>Fail-closed contract: never returns null. A null, blank, malformed, expired or
 * wrong-audience token yields an empty Optional. An infrastructure failure must throw or yield
 * empty, and never a fallback principal. The tenant comes only from the validated
 * {@code firebase.tenant} claim (spec section 10.1), never from request data.
 */
@Implements({"DEC-IDP", "SEC-01"})
public interface TenantAuthenticator {
    Optional<AuthenticatedPrincipal> authenticate(String bearerToken);
}
