package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;

@Implements({"SEC-04"})
public final class DenyAllTenantAuthenticator implements TenantAuthenticator {
    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        return Optional.empty();
    }
}
