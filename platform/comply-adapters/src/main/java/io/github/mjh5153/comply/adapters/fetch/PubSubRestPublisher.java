package io.github.mjh5153.comply.adapters.fetch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Publishes one message to a Pub/Sub topic over the REST API (CUR-02: OkHttp only in adapters.fetch). The endpoint is
 * https, or http on loopback for tests. There is no retry loop here: the outbox relay and Pub/Sub own retries, so a
 * 429, a 5xx, a timeout or a connection failure is a {@link TransientFailure} after exactly one request. No message,
 * response body or token ever appears in an exception (OBS-03, TEST-08).
 */
@Implements({"SCAN-14", "TEST-08"})
public final class PubSubRestPublisher implements CommandPublisher {
    private static final MediaType JSON = MediaType.get("application/json");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OkHttpClient client;
    private final HttpUrl endpoint;
    private final String project;
    private final Supplier<String> token;

    /**
     * The production publisher: one client with the given timeout on every phase and no connection retry, and the
     * Cloud Run metadata server as the token source. The HTTP client stays inside this package.
     */
    public static PubSubRestPublisher forCloudRun(String endpoint, String project, Duration timeout) {
        OkHttpClient client = new OkHttpClient.Builder().callTimeout(timeout).connectTimeout(timeout)
                .readTimeout(timeout).retryOnConnectionFailure(false).build();
        return new PubSubRestPublisher(client, endpoint, project, MetadataServerToken.forCloudRun(client));
    }

    public PubSubRestPublisher(OkHttpClient client, String endpoint, String project, Supplier<String> token) {
        this.client = Objects.requireNonNull(client, "client");
        this.endpoint = Objects.requireNonNull(HttpUrl.parse(Objects.requireNonNull(endpoint, "endpoint")),
                "endpoint must be a URL");
        boolean loopback = this.endpoint.host().equals("localhost") || this.endpoint.host().equals("127.0.0.1");
        if (!this.endpoint.isHttps() && !loopback) {
            throw new IllegalArgumentException("Pub/Sub is reached over HTTPS only");
        }
        if (project == null || !project.matches("[a-z0-9][a-z0-9.:-]{0,127}")) {
            throw new IllegalArgumentException("project must be a Pub/Sub project id");
        }
        this.project = project;
        this.token = Objects.requireNonNull(token, "token");
    }

    @Override
    public void publish(String topic, String messageJson, Map<String, String> attributes) {
        HttpUrl url = endpoint.newBuilder().addPathSegments("v1/projects").addPathSegment(project)
                .addPathSegment("topics").addPathSegment(topic + ":publish").build();
        Request request = new Request.Builder().url(url)
                .header("Authorization", "Bearer " + token.get())
                .post(RequestBody.create(body(messageJson, attributes).getBytes(StandardCharsets.UTF_8), JSON)).build();
        try (Response response = client.newCall(request).execute()) {
            int status = response.code();
            if (response.isSuccessful()) {
                return;
            }
            if (status == 429 || status >= 500) {
                throw new TransientFailure("PUBSUB_UNAVAILABLE");
            }
            throw new IllegalStateException("pubsub rejected: " + status);
        } catch (InterruptedIOException e) {
            throw new TransientFailure("PUBSUB_TIMEOUT");
        } catch (IOException e) {
            throw new TransientFailure("PUBSUB_UNAVAILABLE");
        }
    }

    private static String body(String messageJson, Map<String, String> attributes) {
        ObjectNode message = MAPPER.createObjectNode()
                .put("data", Base64.getEncoder().encodeToString(messageJson.getBytes(StandardCharsets.UTF_8)));
        ObjectNode attrs = message.putObject("attributes");
        attributes.forEach(attrs::put);
        ObjectNode root = MAPPER.createObjectNode();
        root.putArray("messages").add(message);
        return root.toString();
    }

    @Override
    public String toString() {
        return "PubSubRestPublisher[host=" + endpoint.host() + "]";
    }
}
