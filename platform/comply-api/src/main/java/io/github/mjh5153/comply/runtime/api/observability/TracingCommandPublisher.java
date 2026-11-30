package io.github.mjh5153.comply.runtime.api.observability;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.shared.application.port.TraceparentSource;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Adds the current traceparent to a fast-path publish, which runs on the request thread (GCP-12). */
@Implements({"GCP-12"})
public final class TracingCommandPublisher implements CommandPublisher {
    private final CommandPublisher delegate;
    private final TraceparentSource traceparents;

    public TracingCommandPublisher(CommandPublisher delegate, TraceparentSource traceparents) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.traceparents = Objects.requireNonNull(traceparents, "traceparents");
    }

    @Override
    public void publish(String topic, String messageJson, Map<String, String> attributes) {
        if (attributes.containsKey("traceparent")) {
            delegate.publish(topic, messageJson, attributes);
            return;
        }
        Optional<String> current = traceparents.current();
        if (current.isEmpty()) {
            delegate.publish(topic, messageJson, attributes);
            return;
        }
        Map<String, String> traced = new HashMap<>(attributes);
        traced.put("traceparent", current.get());
        delegate.publish(topic, messageJson, Map.copyOf(traced));
    }
}
