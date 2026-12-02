package io.github.mjh5153.comply.runtime.api.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdentityPlatformVerifier;
import io.github.mjh5153.comply.adapters.identity.IdpTenantDirectory;
import io.github.mjh5153.comply.adapters.identity.testing.IdpTestTokens;
import io.github.mjh5153.comply.adapters.identity.testing.OidcTestTokens;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-01", "SEC-04", "INV-07", "DEC-IDP"})
class IdentityPlatformTenantAuthenticatorTest {
    static final String PROJECT = IdpTestTokens.PROJECT;
    static final OidcTestTokens TOKENS = OidcTestTokens.generate();
    static final IdentityPlatformVerifier VERIFIER = IdentityPlatformVerifier.withKey(PROJECT, TOKENS.publicKey(),
            Clock.systemUTC());
    static final TenantId TENANT = new TenantId(UUID.fromString("3f1c2b4a-5d6e-4f70-8a9b-0c1d2e3f4a5b"));

    final List<String> lookedUp = new ArrayList<>();

    IdpTenantDirectory directory(Map<String, TenantId> rows) {
        return idp -> {
            lookedUp.add(idp);
            return Optional.ofNullable(rows.get(idp));
        };
    }

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    @Tag("DEC-IDP")
    void SEC01_INV07_DECIDP_aMappedTenantGivesExactlyThatPrincipalWithKnownRolesOnly() {
        IdentityPlatformTenantAuthenticator authenticator = new IdentityPlatformTenantAuthenticator(VERIFIER,
                directory(Map.of("tenant-a1b2", TENANT)));
        String token = TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1",
                "SCAN_OPERATOR", "CATALOG_REVIEWER", "ROOT", "scan_operator"));

        Optional<AuthenticatedPrincipal> principal = authenticator.authenticate(token);

        assertThat(principal).contains(
                new AuthenticatedPrincipal(TENANT, "user-1", Set.of("SCAN_OPERATOR", "CATALOG_REVIEWER")));
        assertThat(lookedUp).containsExactly("tenant-a1b2");
        assertThat(IdentityPlatformTenantAuthenticator.KNOWN_ROLES).containsExactlyInAnyOrder("CATALOG_REVIEWER",
                "CATALOG_PUBLISHER", "SCAN_OPERATOR", "OUTBOX_RELAY", "DATA_DISPOSER", "DERIVED_STATE_CHECK");
    }

    @Test
    @Tag("SEC-04")
    @Tag("DEC-IDP")
    void SEC04_DECIDP_anUnmappedOrUnverifiedTokenGivesNoPrincipal() {
        IdentityPlatformTenantAuthenticator authenticator = new IdentityPlatformTenantAuthenticator(VERIFIER,
                directory(Map.of("tenant-a1b2", TENANT)));

        assertThat(authenticator.authenticate(TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-zzzz", "user-1"))))
                .as("unmapped").isEmpty();
        assertThat(lookedUp).containsExactly("tenant-zzzz");
        lookedUp.clear();
        Map<String, String> refused = new LinkedHashMap<>();
        refused.put("another project",
                TOKENS.sign(IdpTestTokens.claims("other-project", "tenant-a1b2", "user-1")));
        refused.put("another key",
                OidcTestTokens.generate().sign(IdpTestTokens.claims(PROJECT, "tenant-a1b2", "user-1")));
        refused.put("test authenticator format", "test:" + TENANT.value() + ":user-1:SCAN_OPERATOR");
        refused.put("scheduler token", TOKENS.token("comply-api-scheduler", OidcTestTokens.SCHEDULER_EMAIL));
        refused.put("blank", " ");
        for (Map.Entry<String, String> c : refused.entrySet()) {
            assertThat(authenticator.authenticate(c.getValue())).as(c.getKey()).isEmpty();
        }
        assertThat(authenticator.authenticate(null)).isEmpty();
        assertThat(lookedUp).as("the directory is never asked for an unverified token").isEmpty();
    }

    @Test
    @Tag("SEC-04")
    void SEC04_aRefusalIsLoggedByReasonOnlyNeverByValue() {
        IdentityPlatformTenantAuthenticator authenticator = new IdentityPlatformTenantAuthenticator(VERIFIER,
                directory(Map.of()));
        String unmapped = TOKENS.sign(IdpTestTokens.claims(PROJECT, "tenant-zzzz", "user-9"));
        String otherProject = TOKENS.sign(IdpTestTokens.claims("other-project", "tenant-a1b2", "user-1"));
        LogCapture logs = LogCapture.start();
        try {
            authenticator.authenticate(unmapped);
            authenticator.authenticate(otherProject);
            assertThat(logs.events("tenant_token_refused")).extracting(e -> e.get("reason"))
                    .containsExactly("unmapped", "issuer");
            assertThat(logs.events("tenant_token_refused")).allSatisfy(e -> {
                assertThat(e.keySet()).doesNotContain("tenant", "subject", "token");
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("tenant-zzzz"));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("user-9"));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains(unmapped));
                assertThat(e.values()).noneMatch(v -> String.valueOf(v).contains("other-project"));
            });
        } finally {
            logs.stop();
        }
    }
}
