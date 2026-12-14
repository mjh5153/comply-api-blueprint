package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.AcceptReason;

/** The only accepted body for an accept: a fixed reason, no free text; unknown properties are rejected (RGW-API-11). */
@Implements({"RGW-API-11", "OBS-03"})
@JsonIgnoreProperties(ignoreUnknown = false)
public record AcceptRequest(AcceptReason reason) {
}
