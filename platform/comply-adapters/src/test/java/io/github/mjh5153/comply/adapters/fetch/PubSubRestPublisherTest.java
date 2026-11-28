package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.OkHttpClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The Pub/Sub REST publisher against a WireMock server on loopback; nothing here reaches a real endpoint. */
@Implements({"SCAN-14", "TEST-08"})
class PubSubRestPublisherTest {
    private static final String PATH = "/v1/projects/p1/topics/comply-scan-commands:publish";
    private static final String MESSAGE = "{\"schemaVersion\":1,\"scanId\":\"payload-marker-7f3\"}";
    private static final String TOKEN = "tok-secret-9d2";

    WireMockServer server;

    @BeforeEach
    void start() {
        server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    static OkHttpClient client(Duration timeout) {
        return new OkHttpClient.Builder().callTimeout(timeout).retryOnConnectionFailure(false).build();
    }

    PubSubRestPublisher publisher(Duration timeout) {
        return new PubSubRestPublisher(client(timeout), "http://127.0.0.1:" + server.port(), "p1", () -> TOKEN);
    }

    static Map<String, String> attributes() {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("eventType", "scan.requested");
        attributes.put("schemaVersion", "1");
        return attributes;
    }

    @Test
    @Tag("SCAN-14")
    void SCAN14_publishPostsTheBase64MessageWithABearerToLocalhostOnly() {
        server.stubFor(post(urlPathEqualTo(PATH))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("{\"messageIds\":[\"1\"]}")));

        publisher(Duration.ofSeconds(5)).publish("comply-scan-commands", MESSAGE, attributes());

        String data = Base64.getEncoder().encodeToString(MESSAGE.getBytes(StandardCharsets.UTF_8));
        server.verify(1, postRequestedFor(urlPathEqualTo(PATH))
                .withHeader("Authorization", equalTo("Bearer " + TOKEN))
                .withHeader("Content-Type", equalTo("application/json"))
                .withRequestBody(equalToJson("{\"messages\":[{\"data\":\"" + data
                        + "\",\"attributes\":{\"eventType\":\"scan.requested\",\"schemaVersion\":\"1\"}}]}",
                        false, false)));
        assertThat(server.getAllServeEvents()).hasSize(1);

        // Only https, or http on loopback, is accepted as an endpoint.
        OkHttpClient client = client(Duration.ofSeconds(1));
        assertThatThrownBy(() -> new PubSubRestPublisher(client, "http://pubsub.example.test", "p1", () -> TOKEN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PubSubRestPublisher(client, "http://10.0.0.1", "p1", () -> TOKEN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new PubSubRestPublisher(client, "https://pubsub.googleapis.com", "p1", () -> TOKEN)).isNotNull();
        assertThat(new PubSubRestPublisher(client, "http://localhost:1", "p1", () -> TOKEN)).isNotNull();
        assertThat(new PubSubRestPublisher(client, "http://127.0.0.1:1", "p1", () -> TOKEN)).isNotNull();
    }

    @Test
    @Tag("TEST-08")
    void TEST08_timeouts429And5xxFailWithoutRetryInTheAdapter() {
        for (int status : new int[] {429, 500, 503}) {
            server.resetAll();
            server.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(status)
                    .withBody("{\"error\":\"" + MESSAGE + TOKEN + "\"}")));

            Throwable thrown = catchThrowable(
                    () -> publisher(Duration.ofSeconds(5)).publish("comply-scan-commands", MESSAGE, attributes()));

            assertThat(thrown).as("status " + status).isInstanceOf(TransientFailure.class);
            assertThat(((TransientFailure) thrown).code()).isEqualTo("PUBSUB_UNAVAILABLE");
            assertThat(server.getAllServeEvents()).as("one request, no retry, status " + status).hasSize(1);
            assertNoSecret(thrown);
        }

        server.resetAll();
        server.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(200)
                .withBody("{\"messageIds\":[\"1\"]}").withFixedDelay(1500)));
        Throwable timeout = catchThrowable(
                () -> publisher(Duration.ofMillis(200)).publish("comply-scan-commands", MESSAGE, attributes()));
        assertThat(timeout).isInstanceOf(TransientFailure.class);
        assertThat(((TransientFailure) timeout).code()).isEqualTo("PUBSUB_TIMEOUT");
        assertThat(server.getAllServeEvents()).hasSize(1);
        assertNoSecret(timeout);

        for (int status : new int[] {400, 403}) {
            server.resetAll();
            server.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(status)
                    .withBody("{\"error\":\"" + MESSAGE + TOKEN + "\"}")));

            Throwable rejected = catchThrowable(
                    () -> publisher(Duration.ofSeconds(5)).publish("comply-scan-commands", MESSAGE, attributes()));

            assertThat(rejected).as("status " + status).isInstanceOf(IllegalStateException.class)
                    .hasMessage("pubsub rejected: " + status);
            assertThat(server.getAllServeEvents()).hasSize(1);
            assertNoSecret(rejected);
        }
    }

    private static void assertNoSecret(Throwable thrown) {
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            assertThat(String.valueOf(t.getMessage())).doesNotContain(TOKEN).doesNotContain("payload-marker-7f3");
        }
    }
}
