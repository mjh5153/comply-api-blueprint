package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.scan.domain.FactAssertion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A stored context version, echoed with the server's receivedAt and late flag (CTX-06, DATA-13). */
@Implements({"CTX-06", "DOM-02", "DATA-13"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContextResponse(UUID contextVersionId, UUID supersedes, String contentHash, Instant createdAt,
                              List<AssertionResponse> assertions) {
    public static ContextResponse of(OperatingContextVersion version) {
        return new ContextResponse(version.contextVersionId(), version.supersedes(), version.contentHash().value(),
                version.createdAt(), version.assertions().stream().map(AssertionResponse::of).toList());
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AssertionResponse(String factId, int factVersion, String subject, ValueResponse value, String source,
                                    String method, Instant observedAt, Instant receivedAt, String verification,
                                    String verifierRef, String evidenceRef, boolean late) {
        static AssertionResponse of(FactAssertion a) {
            return new AssertionResponse(a.factId(), a.factVersion(), a.subject(), ValueResponse.of(a.value()),
                    a.source().name(), a.method().name(), a.observedAt(), a.receivedAt(), a.verification().name(),
                    a.verifierRef(), a.evidenceRef(), a.late());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ValueResponse(String state, Object value) {
        static ValueResponse of(FactValue value) {
            if (value instanceof FactValue.Known known) {
                return new ValueResponse("KNOWN", known.value());
            }
            return new ValueResponse(value instanceof FactValue.Unknown ? "UNKNOWN" : "ABSENT", null);
        }
    }
}
