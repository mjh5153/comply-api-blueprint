package io.github.mjh5153.comply.adapters.identity;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SEC-01", "INV-07"})
class ScanCommandAuthenticatorTest {
    private final ScanCommandAuthenticator authenticator = new ScanCommandAuthenticator();

    @Test
    @Tag("SEC-01")
    @Tag("INV-07")
    void SEC01_INV07_onlyAScanCommandTokenWithACanonicalTenantUuidYieldsARolelessPrincipal() {
        UUID tenant = UUID.randomUUID();

        AuthenticatedPrincipal principal = authenticator.authenticate("scan-command:" + tenant).orElseThrow();

        assertThat(principal.tenantId()).isEqualTo(TenantId.of(tenant.toString()));
        assertThat(principal.subjectRef()).isEqualTo("scan-worker");
        assertThat(principal.roles()).isEmpty();

        assertThat(authenticator.authenticate(null)).isEmpty();
        assertThat(authenticator.authenticate("")).isEmpty();
        assertThat(authenticator.authenticate(tenant.toString())).isEmpty();
        assertThat(authenticator.authenticate("Bearer scan-command:" + tenant)).isEmpty();
        assertThat(authenticator.authenticate("operator-target:" + tenant)).isEmpty();
        assertThat(authenticator.authenticate("scan-command:")).isEmpty();
        assertThat(authenticator.authenticate("scan-command:not-a-uuid")).isEmpty();
        assertThat(authenticator.authenticate("scan-command:1-1-1-1-1")).isEmpty();
    }
}
