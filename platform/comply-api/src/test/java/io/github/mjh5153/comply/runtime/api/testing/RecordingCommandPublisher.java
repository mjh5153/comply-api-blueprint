package io.github.mjh5153.comply.runtime.api.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Records what the relay publishes and fails on demand. No network (TEST-04). */
@Implements({"TEST-04", "DEC-RELAY"})
public final class RecordingCommandPublisher implements CommandPublisher {
    public record Published(String topic, String messageJson, Map<String, String> attributes) {
    }

    private final List<Published> published = new CopyOnWriteArrayList<>();
    private final AtomicInteger failures = new AtomicInteger();
    private volatile Runnable beforePublish = () -> {
    };

    @Override
    public void publish(String topic, String messageJson, Map<String, String> attributes) {
        beforePublish.run();
        if (failures.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new IllegalStateException("scripted publisher failure");
        }
        published.add(new Published(topic, messageJson, Map.copyOf(attributes)));
    }

    /** The next n publishes throw. */
    public void failNext(int n) {
        failures.set(n);
    }

    /** Runs at the start of every publish, on the publishing thread, until reset. Lets a test hold a drain open. */
    public void beforeEachPublish(Runnable hook) {
        this.beforePublish = hook;
    }

    public List<Published> published() {
        return List.copyOf(published);
    }

    public void reset() {
        failures.set(0);
        beforePublish = () -> {
        };
        published.clear();
    }

    /** Import this to replace the runtime's publisher. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {
        @Bean
        @Primary
        RecordingCommandPublisher recordingCommandPublisher() {
            return new RecordingCommandPublisher();
        }
    }
}
