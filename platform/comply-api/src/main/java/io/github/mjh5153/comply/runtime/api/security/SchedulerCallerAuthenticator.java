package io.github.mjh5153.comply.runtime.api.security;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Turns a verified Cloud Scheduler OIDC token into the operator-tenant principal that runs the three internal jobs
 * (SEC-01, SCAN-23, TB6). It is consulted only on the exact routes {@link #appliesTo} names: DATA_DISPOSER also
 * authorizes legal holds and tenant deletion, so the scheduler identity must never reach those. An unset or malformed
 * operator tenant, or any token the verifier refuses, gives no principal (SEC-04). Not a Spring bean: the API's one
 * TenantAuthenticator bean stays the tenant sign-in authenticator.
 */
@Implements({"SEC-01", "SEC-04", "SCAN-23"})
public final class SchedulerCallerAuthenticator implements TenantAuthenticator {
    public static final String SUBJECT = "scheduler";
    public static final Set<String> ROLES = Set.of("OUTBOX_RELAY", "DATA_DISPOSER", "DERIVED_STATE_CHECK");
    static final Set<String> ROUTES = Set.of("/internal/outbox/drain", "/internal/disposition/run",
            "/internal/derived-state/check");

    private final GoogleOidcVerifier verifier;
    private final TenantId operatorTenant;

    public SchedulerCallerAuthenticator(GoogleOidcVerifier verifier, String operatorTenantId) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.operatorTenant = parse(operatorTenantId);
    }

    /** True only for POST on one of the three scheduler routes, compared as exact strings. */
    public static boolean appliesTo(String method, String path) {
        return "POST".equals(method) && path != null && ROUTES.contains(path);
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        if (operatorTenant == null) {
            return Optional.empty();
        }
        return verifier.verify(bearerToken).map(email -> new AuthenticatedPrincipal(operatorTenant, SUBJECT, ROLES));
    }

    private static TenantId parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return TenantId.of(value.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
