package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Implements({"RKG-19"})
public record DiffRun(UUID runId, String sourceId, String requestKey, Instant published, Instant effective) {
    public DiffRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
    }
}
