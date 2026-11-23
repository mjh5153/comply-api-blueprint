package io.github.mjh5153.comply.adapters.fetch;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FailureClassifier;
import io.github.mjh5153.comply.ingestion.domain.FetchFailedException;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import io.github.mjh5153.comply.ingestion.domain.FetchStats;
import io.github.mjh5153.comply.ingestion.domain.RetryPolicy;
import io.github.mjh5153.comply.ingestion.domain.StagedContent;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.Proxy;
import java.math.BigInteger;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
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
 * (SEC-16, NG-01, DEC-CRAWL-SCOPE). Only TRANSIENT failures are retried, at most three attempts in all, with full
 * jitter and Retry-After as a floor, and never past the total time budget (REL-03, REL-04, REL-05).
 */
@Implements({"ING-06", "ING-07", "ING-08", "ING-10", "SEC-09", "SEC-11", "SEC-12", "SEC-13", "SEC-14", "SEC-15", "SEC-16",
        "NG-01", "DEC-CRAWL-SCOPE", "REL-03", "REL-04", "REL-05"})
public final class SecureFetcher implements SourceFetcher {
    public static final String VERSION = "secure-fetcher/1";
    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);

    private final OkHttpClient client;
    private final FetchLimits limits;
    private final RetryPolicy retryPolicy;
    private final HostRateLimiter rateLimiter;
    private final Sleeper sleeper;
    private final Clock clock;
    private final String userAgent;
    private final Path tempDir;

    public SecureFetcher(FetcherNetwork network, FetchLimits limits, RetryPolicy retryPolicy,
            HostRateLimiter rateLimiter, Sleeper sleeper, Clock clock, String userAgent, Path tempDir) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.retryPolicy = Objects.requireNonNull(retryPolicy, "retryPolicy");
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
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
        Duration retryAfter;

        FetchStats stats(Instant started, Instant now) {
            return new FetchStats(attempts, retries, rateLimitedWaits, compressedBytes, Duration.between(started, now));
        }
    }

    @Override
    public FetchResult fetch(FetchRequest request) throws FetchFailedException {
        Instant started = clock.instant();
        Instant deadline = started.plus(limits.total());
        Tally tally = new Tally();
        while (true) {
            try {
                FetchResult result = once(request, deadline, tally);
                return new FetchResult(result.httpStatus(), result.finalUri(), result.etag(), result.lastModified(),
                        result.content(), tally.stats(started, clock.instant()));
            } catch (FetchFailedException e) {
                if (!retryPolicy.shouldRetry(e.failureClass(), tally.attempts)) {
                    throw e.withStats(tally.stats(started, clock.instant()));
                }
                Duration wait = retryPolicy.backoff(tally.retries + 1, tally.retryAfter);
                if (!clock.instant().plus(wait).isBefore(deadline)) {
                    throw e.withStats(tally.stats(started, clock.instant()));
                }
                try {
                    sleeper.sleep(wait);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e.withStats(tally.stats(started, clock.instant()));
                }
                tally.retries++;
            }
        }
    }

    private FetchResult once(FetchRequest request, Instant deadline, Tally tally) throws FetchFailedException {
        tally.attempts++;
        tally.retryAfter = null;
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
                    tally.retryAfter = RetryPolicy.parseRetryAfter(response.header("Retry-After"), clock.instant())
                            .orElse(null);
                    if (status < 100 || status > 599) {
                        throw failure(FailureClass.UPSTREAM_ERROR, "HTTP status out of range", null, null);
                    }
                    throw failure(FailureClassifier.forStatus(status), "HTTP " + status, status, null);
                }
                String mediaType = mediaType(response.header("Content-Type"));
                if (mediaType == null || !request.mimeTypes().contains(mediaType)) {
                    throw failure(FailureClass.LIMIT_EXCEEDED, "Content-Type not allowed", status, null);
                }
                String declared = response.header("Content-Length");
                if (declaredLengthExceeds(declared, limits.maxCompressedBytes())) {
                    throw failure(FailureClass.LIMIT_EXCEEDED, "declared Content-Length exceeds the limit", status,
                            null);
                }
                StagedContent content = stage(response.body(), mediaType, response.header("Content-Encoding"),
                        status, tally);
                return new FetchResult(200, uri, response.header("ETag"), response.header("Last-Modified"), content,
                        FetchStats.none());
            } catch (IOException e) {
                boolean pastDeadline = !clock.instant().isBefore(deadline);
                throw failure(classify(e, pastDeadline), e.getClass().getSimpleName(), null,
                        e);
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
            throw failure(FailureClass.POLICY_REJECTED, "target not permitted by the allow rule", null, null);
        }
        HttpUrl url = HttpUrl.parse(uri.toString());
        if (url == null) {
            throw failure(FailureClass.POLICY_REJECTED, "target is not a valid HTTP URL", null, null);
        }
        URI sent = url.uri();
        if (!request.allow().permits(sent)) {
            throw failure(FailureClass.POLICY_REJECTED, "target not permitted by the allow rule once normalized",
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
                .header("Accept-Encoding", "gzip");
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

    private StagedContent stage(ResponseBody body, String mediaType, String contentEncoding, int status, Tally tally)
            throws IOException, FetchFailedException {
        String encoding = contentEncoding == null ? "identity" : contentEncoding.trim().toLowerCase(Locale.ROOT);
        TransportWatch transport = new TransportWatch(body.byteStream());
        LimitedInputStream compressed = new LimitedInputStream(transport, limits.maxCompressedBytes(),
                "compressed body");
        InputStream decoded;
        switch (encoding) {
            case "identity", "" -> decoded = compressed;
            case "gzip", "x-gzip" -> decoded = openGzip(compressed, transport);
            default -> throw failure(FailureClass.UPSTREAM_ERROR, "unsupported Content-Encoding", status, null);
        }
        LimitedInputStream limited = new LimitedInputStream(decoded, limits.maxDecompressedBytes(),
                "decompressed body");
        try {
            return TempFileStagedContent.stage(tempDir, limited, mediaType, compressed::count);
        } finally {
            tally.compressedBytes = compressed.count();
        }
    }

    /** True when a purely numeric Content-Length is over the limit, however large; anything else is unknown. */
    static boolean declaredLengthExceeds(String declared, long limit) {
        if (declared == null || !declared.trim().matches("^[0-9]+$")) {
            return false;
        }
        return new BigInteger(declared.trim()).compareTo(BigInteger.valueOf(limit)) > 0;
    }

    private static InputStream openGzip(InputStream compressed, TransportWatch transport) throws IOException {
        try {
            return new DecodingStream(new GZIPInputStream(compressed), transport);
        } catch (ZipException | EOFException e) {
            throw DecodingStream.wrap(e, transport);
        }
    }

    /** Remembers whether the transport itself failed, so decoder errors can be told apart from dropped connections. */
    private static final class TransportWatch extends FilterInputStream {
        private boolean failed;

        TransportWatch(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            try {
                return super.read();
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            try {
                return super.read(buffer, offset, length);
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }
    }

    /** Rethrows gzip decoder errors (not transport errors) as {@link MalformedBodyException}. */
    private static final class DecodingStream extends FilterInputStream {
        private final TransportWatch transport;

        DecodingStream(InputStream in, TransportWatch transport) {
            super(in);
            this.transport = transport;
        }

        @Override
        public int read() throws IOException {
            try {
                return super.read();
            } catch (ZipException | EOFException e) {
                throw wrap(e, transport);
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            try {
                return super.read(buffer, offset, length);
            } catch (ZipException | EOFException e) {
                throw wrap(e, transport);
            }
        }

        static IOException wrap(IOException e, TransportWatch transport) {
            return transport.failed ? e : new MalformedBodyException("malformed gzip body: " + e.getMessage(), e);
        }
    }

    static String mediaType(String contentType) {
        if (contentType == null) {
            return null;
        }
        int semicolon = contentType.indexOf(';');
        String type = (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).trim()
                .toLowerCase(Locale.ROOT);
        return type.isEmpty() ? null : type;
    }

    static FailureClass classify(Throwable error, boolean pastDeadline) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof LimitExceededException) {
                return FailureClass.LIMIT_EXCEEDED;
            }
            if (t instanceof BlockedAddressException || t instanceof SSLPeerUnverifiedException
                    || t instanceof SSLHandshakeException) {
                return FailureClass.POLICY_REJECTED;
            }
            if (t instanceof MalformedBodyException) {
                return FailureClass.UPSTREAM_ERROR;
            }
        }
        if (pastDeadline) {
            return FailureClass.LIMIT_EXCEEDED;
        }
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException) {
                return FailureClass.TRANSIENT;
            }
            if (t instanceof InterruptedIOException) {
                return FailureClass.LIMIT_EXCEEDED;
            }
        }
        return FailureClass.TRANSIENT;
    }

    private static FetchFailedException failure(FailureClass failureClass, String detail, Integer status,
            Throwable cause) {
        return new FetchFailedException(failureClass, detail, status, FetchStats.none(), cause);
    }
}
