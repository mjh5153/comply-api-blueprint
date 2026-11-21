package io.github.mjh5153.comply.tenancy.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;

/** Service-layer defense in depth on top of RLS (SEC-08). */
@Implements({"SEC-08"})
public final class TenantGuard {
    private TenantGuard() {
    }

    public static void requireSameTenant(TenantId owner) {
        if (!TenantContext.requireCurrent().tenantId().equals(owner)) {
            throw new CrossTenantAccessException();
        }
    }
}
