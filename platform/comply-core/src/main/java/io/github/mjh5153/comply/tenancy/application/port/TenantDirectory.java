package io.github.mjh5153.comply.tenancy.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Optional;

/** Looks up only the current tenant; other tenants are rejected, not hidden (SEC-08). */
@Implements({"SEC-08"})
public interface TenantDirectory {
    Optional<TenantStatus> statusOf(TenantId tenantId);
}
