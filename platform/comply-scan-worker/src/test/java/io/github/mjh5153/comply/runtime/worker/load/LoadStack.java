package io.github.mjh5153.comply.runtime.worker.load;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.runtime.api.ComplyApiApplication;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import io.github.mjh5153.comply.runtime.worker.ComplyScanWorkerApplication;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * What ScanEndToEndIT starts, outside JUnit: one PostgreSQL container, the API as api_rw with a recording publisher,
 * the worker as worker_rw behind {@link LoadPushAuthenticator}, and a bridge that forwards each recorded publish to the
 * worker's push endpoint on a pool of 32 threads, so concurrent scans are not serialised by the bridge. Everything
 * binds to localhost; the model is stubbed by the application's own test wiring and nothing leaves the machine.
 */
@Implements({"TEST-10", "DEC-LOAD-HARNESS"})
final class LoadStack implements AutoCloseable {
    static final String OPERATOR_TENANT = "0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a";
    private static final String TENANT_REF_KEY = "test-tenant-ref-key-0123456789abcdef0123456789";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PostgresTestDatabase db;
    private final ConfigurableApplicationContext api;
    private final ConfigurableApplicationContext worker;
    private final RecordingCommandPublisher publisher;
    private final int apiPort;
    private final int workerPort;
    private final HttpClient pushClient = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final ExecutorService pushPool = Executors.newFixedThreadPool(32, r -> {
        Thread t = new Thread(r, "load-push");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger pushErrors = new AtomicInteger();
    private final Thread bridge;
    private volatile boolean running = true;

    private LoadStack(PostgresTestDatabase db, ConfigurableApplicationContext api,
                      ConfigurableApplicationContext worker, RecordingCommandPublisher publisher) {
        this.db = db;
        this.api = api;
        this.worker = worker;
        this.publisher = publisher;
        this.apiPort = Integer.parseInt(api.getEnvironment().getProperty("local.server.port"));
        this.workerPort = Integer.parseInt(worker.getEnvironment().getProperty("local.server.port"));
        this.bridge = new Thread(this::bridgeLoop, "load-bridge");
        this.bridge.setDaemon(true);
        this.bridge.start();
    }

    static LoadStack start() {
        PostgresTestDatabase db = PostgresTestDatabase.get();
        db.seedTenant(TenantId.of(OPERATOR_TENANT), "ACTIVE");
        Login apiLogin = db.loginAs("api_rw");
        Login migrator = db.migrator();
        Login relay = db.loginAs("outbox_relay");
        Login publisherLogin = db.loginAs("publisher");
        Login workerLogin = db.loginAs("worker_rw");
        // Both applications' classes are on this classpath and the worker's application.yaml comes first, so the API's
        // file is named by the location of the comply-api classes, whether the reactor gives a jar or a directory.
        String location = ComplyApiApplication.class.getProtectionDomain().getCodeSource().getLocation().toString();
        String yaml = location.endsWith("/") ? location + "application.yaml" : "jar:" + location + "!/application.yaml";
        ConfigurableApplicationContext api = null;
        try {
            api = new SpringApplicationBuilder(ComplyApiApplication.class, RecordingCommandPublisher.Config.class)
                    .profiles("test")
                    .run("--spring.config.location=" + yaml,
                            "--server.port=0",
                            "--server.address=127.0.0.1",
                            "--COMPLY_MANAGEMENT_PORT=0",
                            "--COMPLY_DB_URL=" + apiLogin.url(),
                            "--COMPLY_DB_USER=" + apiLogin.username(),
                            "--COMPLY_DB_PASSWORD=" + apiLogin.password(),
                            "--COMPLY_MIGRATOR_USER=" + migrator.username(),
                            "--COMPLY_MIGRATOR_PASSWORD=" + migrator.password(),
                            "--COMPLY_TENANT_REF_KEY=" + TENANT_REF_KEY,
                            "--COMPLY_OPERATOR_TENANT_ID=" + OPERATOR_TENANT,
                            "--COMPLY_PUBLISHER_DB_URL=" + publisherLogin.url(),
                            "--COMPLY_PUBLISHER_DB_USER=" + publisherLogin.username(),
                            "--COMPLY_PUBLISHER_DB_PASSWORD=" + publisherLogin.password(),
                            "--COMPLY_RELAY_DB_URL=" + relay.url(),
                            "--COMPLY_RELAY_DB_USERNAME=" + relay.username(),
                            "--COMPLY_RELAY_DB_PASSWORD=" + relay.password());
            RecordingCommandPublisher publisher = api.getBean(RecordingCommandPublisher.class);
            ConfigurableApplicationContext worker = new SpringApplicationBuilder(ComplyScanWorkerApplication.class,
                    LoadPushAuthenticator.class)
                    .profiles("test")
                    .run("--server.port=0",
                            "--server.address=127.0.0.1",
                            // The worker's component scan finds LoadPushAuthenticator too; the same bean twice is one bean.
                            "--spring.main.allow-bean-definition-overriding=true",
                            "--COMPLY_MANAGEMENT_PORT=0",
                            "--COMPLY_DB_URL=" + workerLogin.url(),
                            "--COMPLY_DB_USER=" + workerLogin.username(),
                            "--COMPLY_DB_PASSWORD=" + workerLogin.password(),
                            "--COMPLY_TENANT_REF_KEY=" + TENANT_REF_KEY);
            System.err.println("push authenticators: " + worker.getBeansOfType(
                    io.github.mjh5153.comply.runtime.worker.security.PushAuthenticator.class).keySet());
            return new LoadStack(db, api, worker, publisher);
        } catch (RuntimeException e) {
            if (api != null) {
                api.close();
            }
            throw e;
        }
    }

    private void bridgeLoop() {
        int forwarded = 0;
        while (running) {
            java.util.List<RecordingCommandPublisher.Published> seen = publisher.published();
            while (forwarded < seen.size()) {
                RecordingCommandPublisher.Published message = seen.get(forwarded++);
                pushPool.execute(() -> forward(message));
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void forward(RecordingCommandPublisher.Published message) {
        try {
            ObjectNode envelope = JSON.createObjectNode();
            ObjectNode inner = envelope.putObject("message");
            inner.put("data", Base64.getEncoder().encodeToString(message.messageJson().getBytes(StandardCharsets.UTF_8)));
            ObjectNode attributes = inner.putObject("attributes");
            message.attributes().forEach(attributes::put);
            inner.put("messageId", UUID.randomUUID().toString());
            inner.put("publishTime", "2026-11-28T10:00:00Z");
            envelope.put("subscription", "projects/p/subscriptions/scan-commands");
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("http://127.0.0.1:" + workerPort + "/internal/pubsub/scan-commands"))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/json")
                    .header("Authorization", LoadPushAuthenticator.HEADER)
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(envelope))).build();
            int status = pushClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status < 200 || status >= 300) {
                pushErrors.incrementAndGet();
                System.err.println("push answered " + status);
            }
        } catch (Exception e) {
            pushErrors.incrementAndGet();
            System.err.println("push failed: " + e.getClass().getSimpleName());
        }
    }

    PostgresTestDatabase db() {
        return db;
    }

    int apiPort() {
        return apiPort;
    }

    /** The worker context's registry: the harness reads comply.scan.cost_micros from it. */
    MeterRegistry workerRegistry() {
        return worker.getBean(MeterRegistry.class);
    }

    RecordingCommandPublisher publisher() {
        return publisher;
    }

    /** Pushes the worker answered with anything but 2xx, or could not be delivered, since the stack started. */
    int pushErrors() {
        return pushErrors.get();
    }

    @Override
    public void close() {
        running = false;
        bridge.interrupt();
        pushPool.shutdown();
        try {
            pushPool.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        worker.close();
        api.close();
    }
}
