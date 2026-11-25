package io.github.mjh5153.comply.normalization.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.Objects;

/** What P2a recorded about the artifact: the source-stated time is the eCFR amendment date (NORM-10). */
@Implements({"FR-04"})
public record BuildContext(SourceId sourceId, String requestKey, SourcePublishedTime sourceStatedAt) {
    public BuildContext {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(sourceStatedAt, "sourceStatedAt");
    }
}
