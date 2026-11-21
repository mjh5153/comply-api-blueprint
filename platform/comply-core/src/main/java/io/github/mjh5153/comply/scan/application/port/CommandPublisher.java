package io.github.mjh5153.comply.scan.application.port;

import io.github.mjh5153.comply.Implements;
import java.util.Map;

/** Pub/Sub adapter in Phase 4; core never sees the client library. */
@Implements({"TF-04"})
public interface CommandPublisher {
    void publish(String topic, String messageJson, Map<String, String> attributes);
}
