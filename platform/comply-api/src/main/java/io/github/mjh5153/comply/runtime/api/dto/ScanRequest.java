package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import java.util.UUID;

/** The only accepted scan body; an unknown member is refused. options must be absent or an empty object (P4a). */
@Implements({"SCAN-01", "SCAN-08", "DATA-31"})
@JsonIgnoreProperties(ignoreUnknown = false)
public record ScanRequest(UUID contextVersionId, UUID scopeVersionId, JsonNode options) {
}
