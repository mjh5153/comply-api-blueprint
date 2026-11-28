package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import java.util.Optional;
import java.util.UUID;

/** Assessment scope versions of the current tenant; rows are insert-only (DATA-13). */
@Implements({"DOM-02", "DATA-13"})
public interface ScopeRepository {
    void insert(AssessmentScopeVersion version);

    Optional<AssessmentScopeVersion> find(UUID scopeVersionId);
}
