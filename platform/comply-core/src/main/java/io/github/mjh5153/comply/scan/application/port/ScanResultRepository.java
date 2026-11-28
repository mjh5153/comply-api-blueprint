package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import java.util.Optional;
import java.util.UUID;

/** The result of a scan of the current tenant; written once (SCAN-05). */
@Implements({"SCAN-05", "SCAN-19"})
public interface ScanResultRepository {
    /** Idempotent: a second insert for the same scan changes nothing. */
    void insert(ScanResult result);

    Optional<ScanResult> find(UUID scanId);
}
