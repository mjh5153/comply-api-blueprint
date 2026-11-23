package io.github.mjh5153.comply.ingestion.application;

import io.github.mjh5153.comply.ingestion.domain.AllowRule;
import io.github.mjh5153.comply.ingestion.domain.License;
import io.github.mjh5153.comply.ingestion.domain.RequestKind;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRequest;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

/** Shapes of the two production sources, with one eCFR part, for the core tests. */
final class Sources {
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));
    static final URI NIST_URI = URI.create("https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/nist.gov/"
            + "SP800-53/rev5/json/NIST_SP-800-53_rev5_catalog.json");
    static final URI VERSIONS_164 =
            URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164");

    private Sources() {
    }

    static URI full164(String date) {
        return URI.create("https://www.ecfr.gov/api/versioner/v1/full/" + date + "/title-45.xml?part=164");
    }

    static SourceDefinition nist() {
        return new SourceDefinition(SourceId.of("nist-sp-800-53-r5-oscal"), "nist", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "oscal-catalog-json", 6,
                List.of("application/json", "text/plain"),
                new AllowRule("raw.githubusercontent.com", 443, "/usnistgov/oscal-content/v1.6.0/", List.of()),
                List.of(new SourceRequest("catalog", RequestKind.DIRECT, NIST_URI, null)));
    }

    static SourceDefinition ecfr() {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"),
                new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=164")),
                List.of(new SourceRequest("part-164", RequestKind.ECFR_VERSIONED, VERSIONS_164,
                        "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=164")));
    }

    static final URI VERSIONS_162 =
            URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=162");

    static URI full162(String date) {
        return URI.create("https://www.ecfr.gov/api/versioner/v1/full/" + date + "/title-45.xml?part=162");
    }

    /** The eCFR source with two parts, so one request can fail while a later one still runs. */
    static SourceDefinition ecfrTwoParts() {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"),
                new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=162", "part=164")),
                List.of(new SourceRequest("part-162", RequestKind.ECFR_VERSIONED, VERSIONS_162,
                                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=162"),
                        new SourceRequest("part-164", RequestKind.ECFR_VERSIONED, VERSIONS_164,
                                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=164")));
    }
}
