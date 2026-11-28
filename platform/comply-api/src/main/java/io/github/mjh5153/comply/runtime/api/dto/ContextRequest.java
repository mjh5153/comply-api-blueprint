package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.AssertionMethod;
import io.github.mjh5153.comply.scan.domain.AssertionSource;
import io.github.mjh5153.comply.scan.domain.VerificationStatus;
import java.util.List;
import java.util.UUID;

/** The only accepted context body: every member is named, typed and bounded; an unknown member is refused. */
@Implements({"CTX-06", "DATA-31", "DOM-02"})
@JsonIgnoreProperties(ignoreUnknown = false)
public record ContextRequest(UUID supersedes, List<AssertionRequest> assertions) {
    @JsonIgnoreProperties(ignoreUnknown = false)
    public record AssertionRequest(String factId, Integer factVersion, String subject, ValueRequest value,
                                   AssertionSource source, AssertionMethod method, String observedAt,
                                   VerificationStatus verification, String verifierRef, String evidenceRef) {
    }

    /** state is KNOWN, UNKNOWN or ABSENT; value is a boolean, an exact number or a string, and only when KNOWN. */
    @JsonIgnoreProperties(ignoreUnknown = false)
    public record ValueRequest(String state, JsonNode value) {
    }
}
