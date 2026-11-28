package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanState;
import java.time.Instant;
import java.util.UUID;

/** A scan's state. RESULT_PERSISTED only once the result is stored; before that the scan is only DURABLY_ACCEPTED. */
@Implements({"SCAN-04", "SCAN-03"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScanStatusResponse(UUID scanId, String status, String catalogVersion, String rulesetVersion,
                                 String engineVersion, Instant acceptedAt, Instant statusChangedAt,
                                 Instant completedAt, String failureCode, String acknowledgment) {
    public static ScanStatusResponse of(Scan scan) {
        return new ScanStatusResponse(scan.scanId(), scan.status().name(), scan.pinned().catalog().value(),
                scan.pinned().ruleset().value(), scan.pinned().engineVersion(), scan.acceptedAt(),
                scan.statusChangedAt(), scan.completedAt(), scan.failureCode(),
                scan.status() == ScanState.COMPLETED ? "RESULT_PERSISTED" : "DURABLY_ACCEPTED");
    }
}
