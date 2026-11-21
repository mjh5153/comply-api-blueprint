package io.github.mjh5153.comply.lifecycle.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;

/** Every derived store is rebuildable from the authoritative record and deletable per tenant (DATA-24). */
@Implements({"DATA-24"})
public interface DerivedCopy {
    String name();

    void rebuild(String fromVersion);

    void invalidate(String key);

    void purge(TenantId tenantId);
}
