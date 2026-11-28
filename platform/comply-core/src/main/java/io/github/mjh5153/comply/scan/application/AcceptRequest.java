package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import java.util.Objects;
import java.util.UUID;

/** A scan request as the tenant sent it. The tenant is never part of it; it comes from the principal (SCAN-08). */
@Implements({"SCAN-01", "SCAN-08"})
public record AcceptRequest(String idempotencyKey, UUID contextVersionId, UUID scopeVersionId, ScanOptions options) {
    public AcceptRequest {
        Objects.requireNonNull(contextVersionId, "contextVersionId");
        Objects.requireNonNull(scopeVersionId, "scopeVersionId");
        Objects.requireNonNull(options, "options");
    }

    /** Never prints the key (OBS-03). */
    @Override
    public String toString() {
        return "AcceptRequest[contextVersionId=" + contextVersionId + ", scopeVersionId=" + scopeVersionId + "]";
    }
}
