package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-06", "SEC-11", "SEC-12", "ING-02"})
class AllowRuleTest {

    static final AllowRule ECFR = new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/",
            List.of("part=160", "part=162", "part=164"));

    @Test
    @Tag("ING-06")
    @Tag("SEC-11")
    void ING06_SEC11_onlyHttpsOnTheExactHostPort443AndPathPrefixIsPermitted() {
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164")))
                .isTrue();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov:443/api/versioner/v1/full/2024-01-01/title-45.xml?part=160")))
                .isTrue();
        assertThat(ECFR.permits(URI.create("http://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164")))
                .as("scheme").isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov:8443/api/versioner/v1/versions/title-45.json?part=164")))
                .as("port").isFalse();
        assertThat(ECFR.permits(URI.create("https://ecfr.gov/api/versioner/v1/versions/title-45.json?part=164")))
                .as("host must be exact").isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov.evil.example/api/versioner/v1/x?part=164")))
                .as("suffix host").isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/search/v1/results?part=164")))
                .as("path prefix").isFalse();
    }

    @Test
    @Tag("SEC-12")
    void SEC12_traversalUserInfoFragmentsAndEncodedSeparatorsAreRejected() {
        for (String uri : List.of(
                "https://www.ecfr.gov/api/versioner/v1/../admin?part=160",
                "https://www.ecfr.gov/api/versioner/v1/./x?part=160",
                "https://www.ecfr.gov/api/versioner/v1/%2e%2e/admin?part=160",
                "https://www.ecfr.gov/api/versioner/v1/a%2Fb?part=160",
                "https://user:pw@www.ecfr.gov/api/versioner/v1/x?part=160",
                "https://www.ecfr.gov/api/versioner/v1/x?part=160#frag",
                "https:///api/versioner/v1/x",
                "https://www.ecfr.gov/api/versioner/v1/..;/..;/search/v1/results?part=164",
                "https://www.ecfr.gov/api/versioner/v1/x;y?part=164")) {
            assertThat(ECFR.permits(URI.create(uri))).as(uri).isFalse();
        }
    }

    @Test
    @Tag("ING-02")
    void ING02_onlyTheListedQueriesArePermittedAndNoQueryMeansNoneAllowed() {
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164"))).isTrue();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=170"))).isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164&part=170"))).isFalse();
        assertThat(ECFR.permits(URI.create("https://www.ecfr.gov/api/versioner/v1/x"))).isFalse();
        AllowRule noQueries = new AllowRule("raw.githubusercontent.com", 443, "/usnistgov/oscal-content/v1.6.0/", List.of());
        assertThat(noQueries.permits(URI.create("https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/a.json")))
                .isTrue();
        assertThat(noQueries.permits(URI.create("https://raw.githubusercontent.com/usnistgov/oscal-content/v1.6.0/a.json?x=1")))
                .isFalse();
    }

    @Test
    @Tag("SEC-11")
    void SEC11_wildcardHostsOtherPortsAndUnanchoredPrefixesAreRejectedAtConstruction() {
        assertThatThrownBy(() -> new AllowRule("*.ecfr.gov", 443, "/api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 8443, "/api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 443, "api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 443, "/api", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("WWW.ECFR.GOV", 443, "/api/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AllowRule("www.ecfr.gov", 443, "/api;x/", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
