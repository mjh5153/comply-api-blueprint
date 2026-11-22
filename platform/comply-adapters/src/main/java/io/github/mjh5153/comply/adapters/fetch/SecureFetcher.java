package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FailureClassifier;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import java.io.IOException;
import java.net.Proxy;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.ConnectionSpec;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * The platform's only outbound HTTP client (SEC-09). Every hop is checked against the source's allow rule before it
 * is sent; redirects are followed by hand, at most {@code maxRedirects} times (ING-06, SEC-11, SEC-12). DNS answers
 * are validated once and used as-is (SEC-13, ING-07). No proxy, cookies, credentials, cache or automatic retries;
 * the User-Agent is fixed (ING-08, SEC-14). The body is staged as bytes and never parsed or followed for links
 * (SEC-16, NG-01, DEC-CRAWL-SCOPE).
 */
@Implements({"ING-06", "ING-07", "ING-08", "SEC-09", "SEC-11", "SEC-12", "SEC-13", "SEC-14", "SEC-16", "NG-01",
        "DEC-CRAWL-SCOPE"})
public final class SecureFetcher implements SourceFetcher {
    public static final String VERSION = "secure-fetcher/1";
    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    private final OkHttpClient client;
    private final FetchLimits limits;
    private final HostRateLimiter rateLimiter;
    private final Clock clock;
    private final String userAgent;
    private final Path tempDir;

    public SecureFetcher(FetcherNetwork network, FetchLimits limits, HostRateLimiter rateLimiter, Clock clock,
            String userAgent, Path tempDir) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.userAgent = Objects.requireNonNull(userAgent, "userAgent");
        this.tempDir = Objects.requireNonNull(tempDir, "tempDir");
        this.client = new OkHttpClient.Builder()
                .dns(new ValidatingDns(network.dns()))
                .socketFactory(network.socketFactory())
                .sslSocketFactory(network.sslSocketFactory(), network.trustManager())
                .proxy(Proxy.NO_PROXY)
                .cookieJar(CookieJar.NO_COOKIES)
                .authenticator(Authenticator.NONE)
                .proxyAuthenticator(Authenticator.NONE)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(false)
                .cache(null)
                .connectionSpecs(List.of(ConnectionSpec.MODERN_TLS))
                .protocols(List.of(Protocol.HTTP_1_1))
                .connectTimeout(limits.connect())
                .readTimeout(limits.read())
                .writeTimeout(limits.read())
                .callTimeout(limits.total())
                .build();
    }

    /** Mutable counters for one fetch call. */
    private static final class Tally {
        int attempts;
        int retries;
        int rateLimitedWaits;
        long compressedBytes;

        FetchStats stats(Instant started, Instant now) {
            return new FetchStats(attempts, retries, rateLimitedWaits, compressedBytes, Duration.between(started, now));
        }
    }

    @Override
    public FetchResult fetch(FetchRequest request) throws FetchFailedException {
        Instant started = clock.instant();
        Instant deadline = started.plus(limits.total());
        Tally tally = new Tally();
        try {
            FetchResult result = once(request, deadline, tally);
            return new FetchResult(result.httpStatus(), result.finalUri(), result.etag(), result.lastModified(),
                    result.content(), tally.stats(started, clock.instant()));
        } catch (FetchFailedException e) {
            throw e.withStats(tally.stats(started, clock.instant()));
        }
    }

    private FetchResult once(FetchRequest request, Instant deadline, Tally tally) throws FetchFailedException {
        tally.attempts++;
        URI uri = request.uri();
        for (int hop = 0; ; hop++) {
            HttpUrl url = checkAllowed(request, uri);
            acquire(request, uri, tally);
            Duration remaining = Duration.between(clock.instant(), deadline);
            if (remaining.isNegative() || remaining.isZero()) {
                throw failure(FailureClass.LIMIT_EXCEEDED, "total time limit reached", null, null);
            }
            Call call = client.newCall(build(request, url));
            call.timeout().timeout(remaining.toMillis(), TimeUnit.MILLISECONDS);
            try (Response response = call.execute()) {
                int status = response.code();
                if (REDIRECTS.contains(status)) {
                    if (hop >= limits.maxRedirects()) {
                        throw failure(FailureClass.POLICY_REJECTED, "more than " + limits.maxRedirects()
                                + " redirects", status, null);
                    }
                    uri = nextHop(uri, response.header("Location"), status);
                    continue;
                }
                if (status == 304) {
                    return new FetchResult(304, uri, response.header("ETag"), response.header("Last-Modified"), null,
                            FetchStats.none());
                }
                if (status != 200) {
                    throw failure(FailureClassifier.forStatus(status), "HTTP " + status, status, null);
                }
                StagedContent content = stage(response.body(), response.header("Content-Type"), tally);
                return new FetchResult(200, uri, response.header("ETag"), response.header("Last-Modified"), content,
                        FetchStats.none());
            } catch (IOException e) {
                throw failure(classify(e), e.getClass().getSimpleName() + ": " + e.getMessage(), null, e);
            }
        }
    }

    /**
     * Checks the hop against the allow rule twice: as given, and as OkHttp will actually send it. OkHttp normalizes
     * what it is given (dot segments, percent-encoding, host case), so the second check is the one that matters; the
     * returned HttpUrl is the object that is sent, so nothing is re-parsed between the check and the request.
     */
    private HttpUrl checkAllowed(FetchRequest request, URI uri) throws FetchFailedException {
        String host = uri.getHost();
        if (host != null && (host.contains(":") || host.startsWith("[") || host.matches("^[0-9.]+$"))) {
            throw failure(FailureClass.POLICY_REJECTED, "IP literal hosts are not allowed", null, null);
        }
        if (!request.allow().permits(uri)) {
            throw failure(FailureClass.POLICY_REJECTED, "not permitted by the allow rule: " + uri, null, null);
        }
        HttpUrl url = HttpUrl.parse(uri.toString());
        if (url == null) {
            throw failure(FailureClass.POLICY_REJECTED, "not a valid HTTP URL: " + uri, null, null);
        }
        URI sent = url.uri();
        if (!request.allow().permits(sent)) {
            throw failure(FailureClass.POLICY_REJECTED, "not permitted by the allow rule once normalized: " + sent,
                    null, null);
        }
        return url;
    }

    private void acquire(FetchRequest request, URI uri, Tally tally) throws FetchFailedException {
        try {
            if (!rateLimiter.acquire(uri.getHost(), request.maxRequestsPerMinute()).isZero()) {
                tally.rateLimitedWaits++;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw failure(FailureClass.TRANSIENT, "interrupted while rate limited", null, e);
        }
    }

    private Request build(FetchRequest request, HttpUrl url) {
        Request.Builder builder = new Request.Builder().url(url).get()
                .header("User-Agent", userAgent)
                .header("Accept", String.join(", ", request.mimeTypes()))
                .header("Accept-Encoding", "identity");
        if (request.etag() != null) {
            builder.header("If-None-Match", request.etag());
        }
        if (request.lastModified() != null) {
            builder.header("If-Modified-Since", request.lastModified());
        }
        return builder.build();
    }

    private URI nextHop(URI current, String location, int status) throws FetchFailedException {
        if (location == null || location.isBlank()) {
            throw failure(FailureClass.UPSTREAM_ERROR, "redirect without Location", status, null);
        }
        try {
            return current.resolve(new URI(location.trim()));
        } catch (java.net.URISyntaxException | IllegalArgumentException e) {
            throw failure(FailureClass.POLICY_REJECTED, "malformed redirect Location", status, e);
        }
    }

    private StagedContent stage(ResponseBody body, String contentType, Tally tally) throws IOException {
        TempFileStagedContent staged = TempFileStagedContent.stage(tempDir, body.byteStream(), contentType, null);
        tally.compressedBytes = staged.compressedBytes();
        return staged;
    }

    static FailureClass classify(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof BlockedAddressException || t instanceof SSLPeerUnverifiedException
                    || t instanceof SSLHandshakeException) {
                return FailureClass.POLICY_REJECTED;
            }
        }
        return FailureClass.TRANSIENT;
    }

    private static FetchFailedException failure(FailureClass failureClass, String detail, Integer status,
            Throwable cause) {
        return new FetchFailedException(failureClass, detail, status, FetchStats.none(), cause);
    }
}
