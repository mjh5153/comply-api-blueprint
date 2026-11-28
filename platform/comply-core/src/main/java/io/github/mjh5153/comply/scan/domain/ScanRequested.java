package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Objects;
import java.util.UUID;

/** The scan.requested v1 message: ids and a hash only (DATA-19, decision 4). */
@Implements({"DATA-19", "DEC-RELAY"})
public record ScanRequested(int schemaVersion, UUID scanId, TenantId tenant, ContentHash fingerprint) {
    public static final String EVENT_TYPE = "scan.requested";
    public static final int SCHEMA_VERSION = 1;

    public ScanRequested {
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(tenant, "tenant");
        Objects.requireNonNull(fingerprint, "fingerprint");
    }

    @Override
    public String toString() {
        return "ScanRequested[scanId=" + scanId + "]";
    }
}
