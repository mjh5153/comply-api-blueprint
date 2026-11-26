package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.failureOf;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-10", "SEC-15"})
class SecureFetcherLimitsTest {

    static TlsUpstreams upstreams;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void start() {
        upstreams = TlsUpstreams.start();
    }

    @AfterAll
    static void stop() {
        upstreams.close();
    }

    @BeforeEach
    void reset() {
        upstreams.reset();
    }

    @AfterEach
    void nothingIsLeftStaged() throws IOException {
        try (Stream<Path> left = Files.list(tempDir)) {
            assertThat(left).as("staged files after the test").isEmpty();
        }
    }

    SecureFetcher fetcher(FetchLimits limits) {
        return FetcherFixtures.fetcher(upstreams.network(), limits, tempDir);
    }

    void serve(ResponseDefinitionBuilder response) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/x")).willReturn(response));
    }

    static ResponseDefinitionBuilder xml() {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/xml");
    }

    static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(plain);
        }
        return out.toByteArray();
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_gzipIsDecodedByTheFetcherAndBothSizesAreReported() throws Exception {
        byte[] plain = "<part>164</part>".repeat(100).getBytes(StandardCharsets.UTF_8);
        byte[] packed = gzip(plain);
        serve(xml().withHeader("Content-Encoding", "gzip").withBody(packed));

        try (FetchResult result = fetcher(FetchLimits.production()).fetch(request("x?part=164"));
                InputStream in = result.content().open()) {
            assertThat(in.readAllBytes()).isEqualTo(plain);
            assertThat(result.content().bytes()).isEqualTo(plain.length);
            assertThat(result.content().compressedBytes()).isEqualTo(packed.length);
            assertThat(result.stats().compressedBytes()).isEqualTo(packed.length);
        }
        upstreams.wireMock().verify(getRequestedFor(urlPathEqualTo("/api/versioner/v1/x"))
                .withHeader("Accept-Encoding", equalTo("gzip")));
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    @Tag("TEST-06")
    void ING10_SEC15_TEST06_oversizedDeclaredStreamedAndDecompressedBodiesAreRejected() throws Exception {
        byte[] big = new byte[2000];
        Arrays.fill(big, (byte) 'x');

        serve(xml().withBody(big));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("Content-Length over the compressed limit").isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        serve(xml().withBody(big).withChunkedDribbleDelay(4, 20));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("chunked body over the compressed limit").isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        byte[] bomb = gzip(new byte[100_000]);
        assertThat(bomb.length).isLessThan(1024);
        serve(xml().withHeader("Content-Encoding", "gzip").withBody(bomb));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("decompressed size over the limit").isEqualTo(FailureClass.LIMIT_EXCEEDED);
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_unknownEncodingsBrokenGzipAndUnexpectedMimeTypesAreRejected() throws Exception {
        serve(xml().withHeader("Content-Encoding", "br").withBody("x"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .isEqualTo(FailureClass.UPSTREAM_ERROR);

        upstreams.reset();
        byte[] packed = gzip("<part>164</part>".repeat(50).getBytes(StandardCharsets.UTF_8));
        serve(xml().withHeader("Content-Encoding", "gzip").withBody(Arrays.copyOf(packed, packed.length / 2)));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .as("truncated gzip").isEqualTo(FailureClass.UPSTREAM_ERROR);

        upstreams.reset();
        serve(aResponse().withStatus(200).withHeader("Content-Type", "text/html").withBody("<html/>"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        serve(aResponse().withStatus(200).withBody("<x/>"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .as("no Content-Type").isEqualTo(FailureClass.LIMIT_EXCEEDED);

        upstreams.reset();
        serve(aResponse().withStatus(200).withHeader("Content-Type", "Application/XML; charset=utf-8")
                .withBody("<x/>"));
        try (FetchResult ok = fetcher(FetchLimits.production()).fetch(request("x?part=164"))) {
            assertThat(ok.content().contentType()).isEqualTo("application/xml");
        }
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_aStalledReadIsTransientAndTheTotalBudgetIsALimit() {
        serve(xml().withBody("<x/>").withFixedDelay(3000));
        assertThat(failureOf(fetcher(FetcherFixtures.small()), request("x?part=164")).failureClass())
                .as("read timeout 2 s").isEqualTo(FailureClass.TRANSIENT);

        FetchLimits shortTotal = new FetchLimits(Duration.ofSeconds(2), Duration.ofSeconds(10), Duration.ofSeconds(1),
                1024, 4096, 3);
        assertThat(failureOf(fetcher(shortTotal), request("x?part=164")).failureClass())
                .as("total budget 1 s").isEqualTo(FailureClass.LIMIT_EXCEEDED);
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_aContentLengthBeyondLongRangeCountsAsOverTheLimit() {
        // Jetty (WireMock) answers 500 to a Content-Length this large, so the check is exercised directly.
        assertThat(SecureFetcher.declaredLengthExceeds("9999999999999999999", 1024)).isTrue();
        assertThat(SecureFetcher.declaredLengthExceeds(" 1025 ", 1024)).isTrue();
        assertThat(SecureFetcher.declaredLengthExceeds("1024", 1024)).isFalse();
        assertThat(SecureFetcher.declaredLengthExceeds("junk", 1024)).isFalse();
        assertThat(SecureFetcher.declaredLengthExceeds(null, 1024)).isFalse();
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_aConnectionDroppedByTheServerIsTransientNotAMalformedBody() {
        serve(aResponse().withFault(Fault.EMPTY_RESPONSE));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).failureClass())
                .isEqualTo(FailureClass.TRANSIENT);
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_anOutOfRangeStatusIsAnUpstreamErrorWithoutAnHttpStatus() {
        serve(aResponse().withStatus(999));

        var failure = failureOf(fetcher(FetchLimits.production()), request("x?part=164"));

        assertThat(failure.failureClass()).isEqualTo(FailureClass.UPSTREAM_ERROR);
        assertThat(failure.httpStatus()).isNull();
        assertThat(failure.getMessage()).isEqualTo("HTTP status out of range");
    }

    @Test
    @Tag("ING-10")
    @Tag("SEC-15")
    void ING10_SEC15_failureDetailsNameOnlyFixedReasonsNeverHeaderValuesOrRedirectTargets() throws Exception {
        String hostile = "HOSTILE-7f3a";
        serve(aResponse().withStatus(200).withHeader("Content-Type", "text/" + hostile).withBody("x"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).getMessage())
                .isEqualTo("Content-Type not allowed");

        upstreams.reset();
        serve(xml().withHeader("Content-Encoding", hostile).withBody("x"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).getMessage())
                .isEqualTo("unsupported Content-Encoding");

        upstreams.reset();
        serve(aResponse().withStatus(302).withHeader("Location", "https://evil.example/" + hostile));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).getMessage())
                .doesNotContain(hostile).doesNotContain("evil.example")
                .isEqualTo("target not permitted by the allow rule");

        upstreams.reset();
        serve(aResponse().withStatus(302).withHeader("Location", "http://[" + hostile + "/"));
        assertThat(failureOf(fetcher(FetchLimits.production()), request("x?part=164")).getMessage())
                .doesNotContain(hostile);
    }
}
