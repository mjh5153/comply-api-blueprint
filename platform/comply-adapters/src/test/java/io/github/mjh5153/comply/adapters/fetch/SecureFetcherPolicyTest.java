package io.github.mjh5153.comply.adapters.fetch;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.failureOf;
import static io.github.mjh5153.comply.adapters.fetch.FetcherFixtures.request;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.testing.TlsUpstreams;
import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.FailureClass;
import io.github.mjh5153.comply.ingestion.domain.FetchRequest;
import io.github.mjh5153.comply.ingestion.domain.FetchResult;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"ING-06", "ING-07", "ING-08", "SEC-11", "SEC-12", "SEC-13", "SEC-14", "SEC-16", "NG-01",
        "DEC-CRAWL-SCOPE", "TEST-16", "PRE-06"})
class SecureFetcherPolicyTest {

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

    SecureFetcher fetcher() {
        return FetcherFixtures.fetcher(upstreams.network(), FetchLimits.production(), tempDir);
    }

    void redirect(String path, String location) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(path))
                .willReturn(aResponse().withStatus(302).withHeader("Location", location)
                        .withHeader("Set-Cookie", "session=abc; Path=/")));
    }

    void xml(String path, String body) {
        upstreams.wireMock().stubFor(get(urlPathEqualTo(path))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/xml")
                        .withHeader("ETag", "\"v2\"").withBody(body)));
    }

    @Test
    @Tag("ING-06")
    @Tag("SEC-11")
    @Tag("SEC-12")
    @Tag("TEST-06")
    void ING06_SEC11_SEC12_TEST06_redirectsAreFollowedOnlyInsideTheAllowRuleAndAtMostThreeTimes() throws Exception {
        redirect("/api/versioner/v1/a", "/api/versioner/v1/b?part=160");
        xml("/api/versioner/v1/b", "<ok/>");
        try (FetchResult result = fetcher().fetch(request("a?part=160"))) {
            assertThat(result.httpStatus()).isEqualTo(200);
            assertThat(result.finalUri()).hasToString(FetcherFixtures.BASE + "b?part=160");
        }

        for (String escape : List.of(
                "http://www.ecfr.gov/api/versioner/v1/b?part=160",
                "https://evil.example/api/versioner/v1/b?part=160",
                "https://www.ecfr.gov:8443/api/versioner/v1/b?part=160",
                "https://www.ecfr.gov/api/search/v1/b?part=160",
                "https://www.ecfr.gov/api/versioner/v1/b?part=170",
                "https://www.ecfr.gov/api/versioner/v1/%2e%2e/admin?part=160")) {
            upstreams.reset();
            redirect("/api/versioner/v1/a", escape);
            assertThat(failureOf(fetcher(), request("a?part=160")).failureClass()).as(escape)
                    .isEqualTo(FailureClass.POLICY_REJECTED);
            assertThat(upstreams.wireMock().getAllServeEvents()).as(escape).hasSize(1);
            assertThat(upstreams.lookups()).as(escape).containsOnly("www.ecfr.gov");
        }

        upstreams.reset();
        redirect("/api/versioner/v1/r1", "/api/versioner/v1/r2?part=160");
        redirect("/api/versioner/v1/r2", "/api/versioner/v1/r3?part=160");
        redirect("/api/versioner/v1/r3", "/api/versioner/v1/r4?part=160");
        redirect("/api/versioner/v1/r4", "/api/versioner/v1/r5?part=160");
        xml("/api/versioner/v1/r5", "<ok/>");
        assertThat(failureOf(fetcher(), request("r1?part=160")).failureClass())
                .isEqualTo(FailureClass.POLICY_REJECTED);
        assertThat(upstreams.wireMock().getAllServeEvents()).as("initial request plus 3 redirects").hasSize(4);
    }

    @Test
    @Tag("ING-07")
    @Tag("SEC-13")
    void ING07_SEC13_blockedAnswersIpLiteralsAndBadCertificatesAreRejectedAndOnlyTheValidatedAddressIsUsed()
            throws Exception {
        for (String blocked : List.of("127.0.0.1", "10.1.2.3", "169.254.169.254", "::1", "fd00:ec2::254",
                "100.64.0.1")) {
            upstreams.reset();
            SecureFetcher fetcher = FetcherFixtures.fetcher(upstreams.networkResolvingTo(blocked),
                    FetchLimits.production(), tempDir);
            assertThat(failureOf(fetcher, request("x?part=160")).failureClass()).as(blocked)
                    .isEqualTo(FailureClass.POLICY_REJECTED);
            assertThat(upstreams.connections()).as(blocked).isEmpty();
        }

        upstreams.reset();
        AllowRule literal = new AllowRule("127.0.0.1", 443, "/x/", List.of());
        FetchRequest toLiteral = new FetchRequest(URI.create("https://127.0.0.1/x/y"), literal, FetcherFixtures.MIME,
                600, null, null);
        assertThat(failureOf(fetcher(), toLiteral).failureClass()).isEqualTo(FailureClass.POLICY_REJECTED);
        assertThat(upstreams.lookups()).isEmpty();
        assertThat(upstreams.connections()).isEmpty();

        upstreams.reset();
        xml("/api/versioner/v1/x", "<ok/>");
        SecureFetcher untrusted = FetcherFixtures.fetcher(upstreams.untrustedNetwork(), FetchLimits.production(),
                tempDir);
        assertThat(failureOf(untrusted, request("x?part=160")).failureClass())
                .as("certificate from an untrusted CA").isEqualTo(FailureClass.POLICY_REJECTED);

        AllowRule otherHost = new AllowRule("www.federalregister.gov", 443, "/api/", List.of());
        FetchRequest wrongName = new FetchRequest(URI.create("https://www.federalregister.gov/api/x"), otherHost,
                FetcherFixtures.MIME, 600, null, null);
        assertThat(failureOf(fetcher(), wrongName).failureClass())
                .as("certificate valid, but not for this host name").isEqualTo(FailureClass.POLICY_REJECTED);

        upstreams.reset();
        xml("/api/versioner/v1/x", "<ok/>");
        try (FetchResult ok = fetcher().fetch(request("x?part=160"))) {
            assertThat(ok.httpStatus()).isEqualTo(200);
        }
        assertThat(upstreams.connections()).extracting(InetSocketAddress::getAddress)
                .extracting(a -> a.getHostAddress()).containsOnly(TlsUpstreams.TEST_ADDRESS);
        assertThat(upstreams.connections()).extracting(InetSocketAddress::getPort).containsOnly(443);
    }

    @Test
    @Tag("ING-08")
    @Tag("SEC-14")
    void ING08_SEC14_everyHopCarriesTheExactUserAgentAndNoCookieOrAuthorizationAnd304IsNotModified()
            throws Exception {
        redirect("/api/versioner/v1/a", "/api/versioner/v1/b?part=160");
        upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/b"))
                .withHeader("If-None-Match", equalTo("\"v1\""))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", "\"v1\"")));
        FetchRequest conditional = new FetchRequest(URI.create(FetcherFixtures.BASE + "a?part=160"),
                FetcherFixtures.ECFR, FetcherFixtures.MIME, 600, "\"v1\"", "Fri, 20 Nov 2026 00:00:00 GMT");

        try (FetchResult result = fetcher().fetch(conditional)) {
            assertThat(result.notModified()).isTrue();
            assertThat(result.content()).isNull();
            assertThat(result.etag()).isEqualTo("\"v1\"");
        }
        for (String path : List.of("/api/versioner/v1/a", "/api/versioner/v1/b")) {
            upstreams.wireMock().verify(getRequestedFor(urlPathEqualTo(path))
                    .withHeader("User-Agent", equalTo(FetcherFixtures.USER_AGENT))
                    .withHeader("Accept", equalTo("application/json, application/xml"))
                    .withHeader("If-None-Match", equalTo("\"v1\""))
                    .withHeader("If-Modified-Since", equalTo("Fri, 20 Nov 2026 00:00:00 GMT"))
                    .withHeader("Cookie", absent())
                    .withHeader("Authorization", absent())
                    .withHeader("Proxy-Authorization", absent()));
        }
    }

    @Test
    @Tag("SEC-16")
    @Tag("NG-01")
    @Tag("DEC-CRAWL-SCOPE")
    void SEC16_NG01_DECCRAWLSCOPE_aPageFullOfLinksIsStoredAsBytesAndCausesExactlyOneRequest() throws Exception {
        StringBuilder page = new StringBuilder("<html><body>");
        for (int i = 0; i < 50; i++) {
            page.append("<a href=\"/api/versioner/v1/x").append(i).append("?part=160\">x</a>")
                    .append("<img src=\"/api/versioner/v1/i").append(i).append("?part=160\">");
        }
        page.append("<script src=\"/api/versioner/v1/s.js?part=160\"></script></body></html>");
        xml("/api/versioner/v1/page", page.toString());

        try (FetchResult result = fetcher().fetch(request("page?part=160"));
                InputStream in = result.content().open()) {
            assertThat(new String(in.readAllBytes(), StandardCharsets.UTF_8)).isEqualTo(page.toString());
        }
        assertThat(upstreams.wireMock().getAllServeEvents()).hasSize(1);
        assertThat(upstreams.lookups()).hasSize(1);
    }

    @Test
    @Tag("ING-08")
    @Tag("SEC-14")
    void ING08_SEC14_anEtagOrLastModifiedThatIsTooLongOrNotPrintableAsciiIsDroppedFromTheResult() throws Exception {
        String goodDate = "Fri, 20 Nov 2026 00:00:00 GMT";
        String[][] cases = {
                {"a".repeat(513), goodDate, "drop", "keep"},
                {"caf\u00e9", goodDate, "drop", "keep"},
                {"\"ok\"", "Fri, 20 Nov 2026 00:00:00\u0007 GMT", "keep", "drop"}};
        for (String[] validators : cases) {
            upstreams.reset();
            upstreams.wireMock().stubFor(get(urlPathEqualTo("/api/versioner/v1/v"))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/xml")
                            .withHeader("ETag", validators[0]).withHeader("Last-Modified", validators[1])
                            .withBody("<ok/>")));
            try (FetchResult result = fetcher().fetch(request("v?part=160"))) {
                assertThat(result.httpStatus()).isEqualTo(200);
                if (validators[2].equals("drop")) {
                    assertThat(result.etag()).isNull();
                } else {
                    assertThat(result.etag()).isEqualTo(validators[0]);
                }
                if (validators[3].equals("drop")) {
                    assertThat(result.lastModified()).isNull();
                } else {
                    assertThat(result.lastModified()).isEqualTo(validators[1]);
                }
            }
        }
    }
}
