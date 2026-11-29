package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.util.Objects;

/**
 * Refuses the current tenant once its deletion was requested (DATA-15). Other states are not this check's concern:
 * SUSPENDED keeps its existing handling. It lives in the lifecycle slice, which already depends on tenancy, so the
 * slices stay free of cycles.
 */
@Implements({"DATA-15"})
public final class ActiveTenantCheck {
    private final TenantDirectory directory;

    public ActiveTenantCheck(TenantDirectory directory) {
        this.directory = Objects.requireNonNull(directory, "directory");
    }

    public void requireActive() {
        boolean deleting = directory.statusOf(TenantContext.requireCurrent().tenantId())
                .filter(s -> s == TenantStatus.DELETION_REQUESTED).isPresent();
        if (deleting) {
            throw new LifecycleException(LifecycleError.TENANT_NOT_ACTIVE);
        }
    }
}
