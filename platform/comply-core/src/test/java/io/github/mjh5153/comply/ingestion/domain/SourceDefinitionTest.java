package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-01", "ING-01", "SEC-10"})
class SourceDefinitionTest {

    static final AllowRule ECFR_ALLOW = new AllowRule("www.ecfr.gov", 443, "/api/versioner/v1/", List.of("part=164"));

    static SourceRequest ecfr164() {
        return new SourceRequest("part-164", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164"),
                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=164");
    }

    static SourceDefinition ecfr(List<SourceRequest> requests, AllowRule allow) {
        return new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 6,
                List.of("application/json", "application/xml"), allow, requests);
    }

    @Test
    @Tag("FR-01")
    @Tag("ING-01")
    @Tag("SEC-10")
    void FR01_ING01_SEC10_aSourceIsAFixedListOfAllowedRequestsAndEveryUriMustMatchItsAllowRule() {
        SourceDefinition source = ecfr(List.of(ecfr164()), ECFR_ALLOW);
        assertThat(source.requests()).extracting(SourceRequest::key).containsExactly("part-164");
        assertThat(source.requests().get(0).contentUri(LocalDate.of(2024, 12, 12)))
                .hasToString("https://www.ecfr.gov/api/versioner/v1/full/2024-12-12/title-45.xml?part=164");

        SourceRequest offList = new SourceRequest("part-170", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=170"),
                "https://www.ecfr.gov/api/versioner/v1/full/{date}/title-45.xml?part=170");
        assertThatThrownBy(() -> ecfr(List.of(offList), ECFR_ALLOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("part-170");

        SourceRequest badTemplate = new SourceRequest("part-164", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/versions/title-45.json?part=164"),
                "https://evil.example/api/versioner/v1/full/{date}/title-45.xml?part=164");
        assertThatThrownBy(() -> ecfr(List.of(badTemplate), ECFR_ALLOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("ING-01")
    void ING01_invalidRegistryEntriesFailConstruction() {
        assertThatThrownBy(() -> ecfr(List.of(), ECFR_ALLOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ecfr(List.of(ecfr164(), ecfr164()), ECFR_ALLOW))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate");
        assertThatThrownBy(() -> new SourceDefinition(SourceId.of("ecfr-title45-hipaa"), "ecfr", true, "platform-team",
                Duration.ofDays(1), Duration.ofDays(2), License.PUBLIC_DOMAIN_US_GOV, "ecfr-full-xml", 0,
                List.of("application/xml"), ECFR_ALLOW, List.of(ecfr164())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceRequest("part-164", RequestKind.DIRECT,
                URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164"), "https://www.ecfr.gov/{date}"))
                .as("DIRECT requests carry no template").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceRequest("part-164", RequestKind.ECFR_VERSIONED,
                URI.create("https://www.ecfr.gov/api/versioner/v1/x?part=164"), "https://www.ecfr.gov/no-date"))
                .as("template needs {date}").isInstanceOf(IllegalArgumentException.class);
    }
}
