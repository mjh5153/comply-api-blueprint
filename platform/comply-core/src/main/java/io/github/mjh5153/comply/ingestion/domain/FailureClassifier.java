package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Set;

/** Maps a final HTTP status to a failure class. 429 and gateway errors are transient; any other error is not. */
@Implements({"REL-03"})
public final class FailureClassifier {
    private static final Set<Integer> TRANSIENT = Set.of(429, 502, 503, 504);
    private static final Set<Integer> NOT_FAILURES = Set.of(200, 304, 301, 302, 303, 307, 308);

    private FailureClassifier() {
    }

    public static FailureClass forStatus(int status) {
        if (status < 100 || status > 599 || NOT_FAILURES.contains(status)) {
            throw new IllegalArgumentException("status " + status + " is not a failure status");
        }
        return TRANSIENT.contains(status) ? FailureClass.TRANSIENT : FailureClass.UPSTREAM_ERROR;
    }
}
