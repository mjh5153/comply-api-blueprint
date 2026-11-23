package io.github.mjh5153.comply.runtime.ingestion;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;

/**
 * Synthetic upstream answers at the registry's real paths (the hosts are routed to WireMock by TlsUpstreams). The
 * three eCFR parts get different XML bodies: identical bytes would share one artifact key, which is correct
 * behavior but would hide a per-part bug in these tests.
 */
final class UpstreamStubs {
    static final String NIST_PATH =
            "/usnistgov/oscal-content/v1.6.0/nist.gov/SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json";
    static final String VERSIONS_PATH = "/api/versioner/v1/versions/title-45.json";
    static final String CONTENT_PATH = "/api/versioner/v1/full/2026-10-01/title-45.xml";
    static final List<String> PARTS = List.of("160", "162", "164");
    static final String NIST_ETAG = "\"n1\"";

    private static final String OSCAL = """
            {"catalog": {"uuid": "00000000-0000-4000-8000-000000000000",
              "metadata": {"title": "Synthetic catalog", "last-modified": "2026-08-15T00:00:00.000000-04:00",
                           "version": "5.2.0", "oscal-version": "1.1.3"},
              "groups": []}}
            """;

    private UpstreamStubs() {
    }

    static void stubAll(WireMockServer wireMock) {
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(5)
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withHeader("ETag", NIST_ETAG).withBody(OSCAL)));
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(2).withHeader("If-None-Match", equalTo(NIST_ETAG))
                .willReturn(aResponse().withStatus(304).withHeader("ETag", NIST_ETAG)));
        for (String part : PARTS) {
            wireMock.stubFor(get(urlPathEqualTo(VERSIONS_PATH)).withQueryParam("part", equalTo(part))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                            .withBody("{\"content_versions\": [], \"meta\": {\"title\": \"45\","
                                    + " \"latest_amendment_date\": \"2026-10-01\"}}")));
            wireMock.stubFor(get(urlPathEqualTo(CONTENT_PATH)).withQueryParam("part", equalTo(part))
                    .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/xml")
                            .withBody("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<DIV5 N=\"" + part
                                    + "\" TYPE=\"PART\"><HEAD>PART " + part + " synthetic fixture</HEAD></DIV5>\n")));
        }
    }

    /** NIST answers 503 to everything, ahead of the normal stubs. */
    static void nistUnavailable(WireMockServer wireMock) {
        wireMock.stubFor(get(urlPathEqualTo(NIST_PATH)).atPriority(1).willReturn(aResponse().withStatus(503)));
    }

    static int contentRequests(WireMockServer wireMock) {
        return wireMock.countRequestsMatching(
                getRequestedFor(urlPathMatching("/api/versioner/v1/full/.*")).build()).getCount();
    }
}
