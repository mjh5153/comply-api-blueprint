package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;

/**
 * Copy runs (RKG-0b): db-bootstrap's sample-draft and demo-draft steps copy a citation subtree verbatim from the newest
 * crawler run into a run with one of these request keys. Every other run is a crawler run. db-bootstrap.sh lists the
 * same keys; CopyRunKeysScriptTest keeps the two in step.
 */
@Implements({"RKG-12"})
public final class CopyRun {
    /** In the order db-bootstrap.sh lists them. */
    public static final List<String> REQUEST_KEYS = List.of("rgw5-sample", "demo");

    private CopyRun() {
    }

    public static boolean isCopy(String requestKey) {
        return REQUEST_KEYS.contains(requestKey);
    }
}
