package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.Scan;
import java.util.UUID;

/** The acknowledgment of a scan request: the scan is durably recorded, not yet evaluated (SCAN-03). */
@Implements({"SCAN-03"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScanAccepted(UUID scanId, String status, String catalogVersion, String rulesetVersion,
                           int estimatedCompletionSeconds, String acknowledgment, Boolean deduplicated) {
    public static ScanAccepted of(Scan scan, int estimatedCompletionSeconds, boolean deduplicated) {
        return new ScanAccepted(scan.scanId(), scan.status().name(), scan.pinned().catalog().value(),
                scan.pinned().ruleset().value(), estimatedCompletionSeconds, "DURABLY_ACCEPTED",
                deduplicated ? Boolean.TRUE : null);
    }
}
