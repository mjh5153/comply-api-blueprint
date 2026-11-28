package io.github.mjh5153.comply.adapters.pubsub;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import java.util.Map;

/**
 * The publisher while no Pub/Sub project is configured: every publish fails, so the fast path leaves the outbox row
 * unpublished for the drain (DEC-RELAY). Nothing here touches the network.
 */
@Implements({"TF-04", "DEC-RELAY"})
public final class UnconfiguredCommandPublisher implements CommandPublisher {
    @Override
    public void publish(String topic, String messageJson, Map<String, String> attributes) {
        throw new IllegalStateException("pubsub not configured");
    }
}
