package io.github.mjh5153.comply.adapters.fetch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * The service account's access token from the GCE/Cloud Run metadata server, cached until 60 seconds before it
 * expires. Production only: tests pass a fixed token supplier and never construct this against a real host. The token
 * is never printed, logged or put in an exception (OBS-03).
 */
@Implements({"SCAN-14", "DEC-RELAY"})
public final class MetadataServerToken implements Supplier<String> {
    public static final String DEFAULT_URL =
            "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token";
    private static final Duration MARGIN = Duration.ofSeconds(60);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OkHttpClient client;
    private final String url;
    private final Clock clock;
    private String token;
    private Instant refreshAt = Instant.MIN;

    public MetadataServerToken(OkHttpClient client, String url, Clock clock) {
        this.client = Objects.requireNonNull(client, "client");
        this.url = Objects.requireNonNull(url, "url");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public static MetadataServerToken forCloudRun(OkHttpClient client) {
        return new MetadataServerToken(client, DEFAULT_URL, SystemClock.utc());
    }

    @Override
    public synchronized String get() {
        Instant now = clock.instant();
        if (token == null || !now.isBefore(refreshAt)) {
            fetch(now);
        }
        return token;
    }

    private void fetch(Instant now) {
        Request request = new Request.Builder().url(url).header("Metadata-Flavor", "Google").get().build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new TransientFailure("PUBSUB_TOKEN_UNAVAILABLE");
            }
            JsonNode body = MAPPER.readTree(response.body().byteStream());
            String accessToken = body.path("access_token").asText("");
            long expiresIn = body.path("expires_in").asLong(0);
            if (accessToken.isEmpty() || expiresIn <= 0) {
                throw new TransientFailure("PUBSUB_TOKEN_UNAVAILABLE");
            }
            token = accessToken;
            refreshAt = now.plusSeconds(expiresIn).minus(MARGIN);
        } catch (IOException e) {
            throw new TransientFailure("PUBSUB_TOKEN_UNAVAILABLE");
        }
    }

    @Override
    public String toString() {
        return "MetadataServerToken[cached=" + (token != null) + "]";
    }
}
