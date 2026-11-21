package io.github.mjh5153.comply.shared.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Objects;

/** Shared regulatory catalog vs tenant-owned data; never inferred from a nullable tenant field. */
@Implements({"INV-06", "SEC-07", "FR-12"})
public sealed interface Scope permits Scope.SharedCatalog, Scope.Tenant {

    static Scope sharedCatalog() {
        return SharedCatalog.INSTANCE;
    }

    static Scope tenant(TenantId tenantId) {
        return new Tenant(tenantId);
    }

    enum SharedCatalog implements Scope {
        INSTANCE
    }

    record Tenant(TenantId tenantId) implements Scope {
        public Tenant {
            Objects.requireNonNull(tenantId, "tenant scope requires a tenant id");
        }
    }
}
