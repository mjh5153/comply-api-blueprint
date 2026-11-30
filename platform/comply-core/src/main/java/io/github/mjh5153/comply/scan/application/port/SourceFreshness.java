package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** When each catalog source last succeeded (DATA-42). Read-only. */
@Implements({"DATA-42"})
@FunctionalInterface
public interface SourceFreshness {
    /** Source id to the latest non-FAILED finish, sorted by source id; empty when the source has never succeeded. */
    Map<String, Optional<Instant>> lastSuccessBySource();
}
