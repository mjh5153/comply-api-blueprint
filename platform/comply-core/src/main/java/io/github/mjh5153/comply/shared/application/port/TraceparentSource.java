package io.github.mjh5153.comply.shared.application.port;

import io.github.mjh5153.comply.Implements;
import java.util.Optional;

/** The current W3C traceparent, if a trace is active (GCP-12). Core never sees the tracing library. */
@Implements({"GCP-12"})
@FunctionalInterface
public interface TraceparentSource {
    Optional<String> current();

    static TraceparentSource none() {
        return Optional::empty;
    }
}
