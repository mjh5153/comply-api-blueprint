package io.github.mjh5153.comply.tenancy.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;

/** Validates a bearer token (signature, issuer, audience, expiry) and maps the tenant claim. */
@Implements({"DEC-IDP", "SEC-01"})
public interface TenantAuthenticator {
    Optional<AuthenticatedPrincipal> authenticate(String bearerToken);
}
