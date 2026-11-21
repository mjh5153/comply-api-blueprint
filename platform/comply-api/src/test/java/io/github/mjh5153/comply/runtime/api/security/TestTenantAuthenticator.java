package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Optional;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Accepts "test:<tenant-uuid>:<subject-ref>" only under the test profile. */
@Component
@Profile("test")
public class TestTenantAuthenticator implements TenantAuthenticator {

    public static String tokenFor(TenantId tenant, String subjectRef) {
        return "test:" + tenant.value().toString() + ":" + subjectRef;
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        String[] parts = bearerToken.split(":");
        if (parts.length != 3 || !parts[0].equals("test")) {
            return Optional.empty();
        }
        try {
            return Optional.of(new AuthenticatedPrincipal(TenantId.of(parts[1]), parts[2], Set.of("analyst")));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
