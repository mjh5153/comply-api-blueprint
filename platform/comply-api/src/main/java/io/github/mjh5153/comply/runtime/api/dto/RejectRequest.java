package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.RejectReason;

/** The only accepted body: a fixed reason, no free text (decision 13); unknown properties are rejected. */
@Implements({"SCAN-07", "OBS-03"})
@JsonIgnoreProperties(ignoreUnknown = false)
public record RejectRequest(RejectReason reason) {
}
