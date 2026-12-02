package io.github.mjh5153.comply.runtime.api.security;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdentityPlatformVerifier;
import io.github.mjh5153.comply.adapters.identity.IdpTenantDirectory;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.port.TenantAuthenticator;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tenant sign-in (DEC-IDP): a verified Identity Platform ID token, its firebase.tenant mapped to a Comply tenant.
 * The tenant comes only from the verified token (INV-07). Unknown role names are dropped. An unverified or unmapped
 * token gives no principal (SEC-04); an unmapped one is logged as tenant_token_refused, reason unmapped.
 */
@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
public final class IdentityPlatformTenantAuthenticator implements TenantAuthenticator {
    /** Every role name the code checks: the four controller ROLE constants and ReviewRole (Gate B D3). */
    static final Set<String> KNOWN_ROLES = Set.of("CATALOG_REVIEWER", "CATALOG_PUBLISHER", "SCAN_OPERATOR",
            "OUTBOX_RELAY", "DATA_DISPOSER", "DERIVED_STATE_CHECK");
    private static final Logger LOG = LoggerFactory.getLogger(IdentityPlatformTenantAuthenticator.class);

    private final IdentityPlatformVerifier verifier;
    private final IdpTenantDirectory directory;

    public IdentityPlatformTenantAuthenticator(IdentityPlatformVerifier verifier, IdpTenantDirectory directory) {
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    @Override
    public Optional<AuthenticatedPrincipal> authenticate(String bearerToken) {
        Optional<IdentityPlatformVerifier.Identity> identity = verifier.verify(bearerToken);
        if (identity.isEmpty()) {
            return Optional.empty();
        }
        Optional<TenantId> tenant = directory.tenantFor(identity.get().idpTenant());
        if (tenant.isEmpty()) {
            LOG.warn("tenant token refused", kv("event", "tenant_token_refused"), kv("reason", "unmapped"));
            return Optional.empty();
        }
        Set<String> roles = identity.get().roles().stream().filter(KNOWN_ROLES::contains)
                .collect(Collectors.toUnmodifiableSet());
        return Optional.of(new AuthenticatedPrincipal(tenant.get(), identity.get().subject(), roles));
    }
}
