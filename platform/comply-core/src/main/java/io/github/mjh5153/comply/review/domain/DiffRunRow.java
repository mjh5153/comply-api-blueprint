package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.UUID;

@Implements({"RKG-19"})
public record DiffRunRow(String side, UUID runId, String sourceId, String requestKey, Instant published,
                         Instant effective) {
}
