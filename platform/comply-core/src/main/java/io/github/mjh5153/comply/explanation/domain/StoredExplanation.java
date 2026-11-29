package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** One stored explanation row: its key, state, the gate finding that refused or failed it, and the body if any. */
@Implements({"SCAN-22", "SEC-06", "INV-13"})
public record StoredExplanation(UUID explanationId, ExplanationKey key, ExplanationStatus status,
                                Optional<GateFinding> finding, Optional<Explanation> body, Instant createdAt) {
    public StoredExplanation {
        Objects.requireNonNull(explanationId, "explanationId");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(finding, "finding");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(createdAt, "createdAt");
    }

    /** Ids and codes only; never the summaries (OBS-03). */
    @Override
    public String toString() {
        return "StoredExplanation[explanationId=" + explanationId + ", status=" + status + ", finding="
                + finding.map(Enum::name).orElse("none") + "]";
    }
}
