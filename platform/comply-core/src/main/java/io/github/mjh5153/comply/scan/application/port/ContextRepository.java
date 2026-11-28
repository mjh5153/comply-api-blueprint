package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import java.util.Optional;
import java.util.UUID;

/** Operating context versions of the current tenant; rows are insert-only (DATA-13). */
@Implements({"DOM-02", "DATA-13"})
public interface ContextRepository {
    void insert(OperatingContextVersion version);

    Optional<OperatingContextVersion> find(UUID contextVersionId);
}
