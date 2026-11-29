package io.github.mjh5153.comply.lifecycle.application;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A tenant whose deletion was requested may no longer act; the other states are unchanged by this phase. */
@Implements({"DATA-15"})
class ActiveTenantCheckTest {
    private static final TenantId TENANT = new TenantId(UUID.randomUUID());
    private static final AuthenticatedPrincipal PRINCIPAL = new AuthenticatedPrincipal(TENANT, "sub", Set.of());

    private static void check(Optional<TenantStatus> status) {
        TenantContext.runAs(PRINCIPAL, () -> new ActiveTenantCheck(id -> status).requireActive());
    }

    @Test
    @Tag("DATA-15")
    void DATA15_deletionRequestedTenantIsNotActive() {
        assertThatThrownBy(() -> check(Optional.of(TenantStatus.DELETION_REQUESTED)))
                .isInstanceOf(LifecycleException.class)
                .extracting(e -> ((LifecycleException) e).error()).isEqualTo(LifecycleError.TENANT_NOT_ACTIVE);
        assertThatCode(() -> check(Optional.of(TenantStatus.ACTIVE))).doesNotThrowAnyException();
        assertThatCode(() -> check(Optional.of(TenantStatus.SUSPENDED))).doesNotThrowAnyException();
        // A tenant the directory does not know is not this check's concern: the request's own handling decides.
        assertThatCode(() -> check(Optional.empty())).doesNotThrowAnyException();
    }
}
