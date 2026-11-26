package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.util.Objects;
import java.util.UUID;

/** A normalization run as a catalog member: lineage only, never content (DATA-23). */
@Implements({"NORM-17"})
public record MemberRun(UUID runId, SourceId sourceId, String requestKey, ContentHash contentHash) {
    public MemberRun {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(contentHash, "contentHash");
    }

    boolean sameRequest(MemberRun other) {
        return sourceId.equals(other.sourceId) && requestKey.equals(other.requestKey);
    }
}
