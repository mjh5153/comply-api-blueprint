package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.vertex.VertexTransport;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.Objects;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;

/**
 * The Vertex AI HTTP client (CUR-02: OkHttp only in adapters.fetch). HTTPS only, except loopback for tests. No
 * redirects, no retries, one call timeout, a capped response body. It has no logger and keeps no bearer.
 */
@Implements({"CUR-02", "GCP-07", "INV-20", "AGT-25"})
public final class VertexHttpTransport implements VertexTransport {
    private static final MediaType JSON = MediaType.get("application/json");
    private final HttpUrl base;
    private final OkHttpClient client;

    public VertexHttpTransport(String baseUrl, Duration timeout) {
        this.base = Objects.requireNonNull(HttpUrl.parse(baseUrl), "baseUrl");
        boolean loopback = base.host().equals("127.0.0.1") || base.host().equals("localhost");
        if (!base.isHttps() && !loopback) {
            throw new IllegalArgumentException("Vertex AI is reached over HTTPS only");
        }
        this.client = new OkHttpClient.Builder().callTimeout(timeout).followRedirects(false)
                .followSslRedirects(false).retryOnConnectionFailure(false).build();
    }

    public static VertexHttpTransport forLocation(String location, Duration timeout) {
        if (location == null || !location.matches("[a-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("location must be a Vertex AI region");
        }
        if (location.equals("global")) {
            return new VertexHttpTransport("https://aiplatform.googleapis.com", timeout);
        }
        return new VertexHttpTransport("https://" + location + "-aiplatform.googleapis.com", timeout);
    }

    @Override
    public Reply post(String path, String bearer, String jsonBody) {
        Request request = new Request.Builder().url(base.newBuilder().encodedPath(path).build())
                .header("Authorization", "Bearer " + bearer)
                .post(RequestBody.create(jsonBody, JSON)).build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            BufferedSource source = body.source();
            if (source.request(MAX_RESPONSE_BYTES + 1L)) {
                throw new ModelCallException(ModelCallException.Kind.OVERSIZE);
            }
            return new Reply(response.code(), source.getBuffer().readUtf8());
        } catch (InterruptedIOException e) {
            throw new ModelCallException(ModelCallException.Kind.TIMEOUT);
        } catch (IOException e) {
            throw new ModelCallException(ModelCallException.Kind.UNAVAILABLE);
        }
    }

    @Override
    public String toString() {
        return "VertexHttpTransport[host=" + base.host() + "]";
    }
}
