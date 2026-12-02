package io.github.mjh5153.comply.adapters.identity;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Optional;

/** Maps an Identity Platform tenant ID to the Comply tenant; empty when there is no mapping or it cannot be read. */
@Implements({"DEC-IDP", "SEC-04"})
public interface IdpTenantDirectory {
    Optional<TenantId> tenantFor(String idpTenantId);
}
