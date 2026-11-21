package io.github.mjh5153.comply.tenancy.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Objects;
import java.util.Set;

/** The only source of a request's tenant (SEC-01, INV-07). subjectRef is opaque; no PII. */
@Implements({"SEC-01", "INV-07"})
public record AuthenticatedPrincipal(TenantId tenantId, String subjectRef, Set<String> roles) {
    public AuthenticatedPrincipal {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(subjectRef, "subjectRef");
        roles = Set.copyOf(roles);
    }
}
