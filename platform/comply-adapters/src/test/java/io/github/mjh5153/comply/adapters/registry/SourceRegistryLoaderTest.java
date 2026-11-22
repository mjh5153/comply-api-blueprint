package io.github.mjh5153.comply.adapters.registry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-01", "ING-02", "SEC-10", "NG-04", "ARCH-11"})
class SourceRegistryLoaderTest {

    static final Path SOURCES = Path.of("../comply-ingestion/src/main/resources/sources");

    static Map<String, String> realFiles() throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        for (String name : List.of("nist-sp-800-53-r5-oscal.yaml", "ecfr-title45-hipaa.yaml")) {
            files.put(name, Files.readString(SOURCES.resolve(name)));
        }
        return files;
    }

    static Map<String, String> withEcfr(String transformed) throws Exception {
        Map<String, String> files = realFiles();
        files.put("ecfr-title45-hipaa.yaml", transformed);
        return files;
    }

    @Test
    @Tag("ING-01")
    void ING01_theReviewedRegistryLoadsBothSourcesWithAStableHash() throws Exception {
        SourceRegistry registry = SourceRegistryLoader.fromYaml(realFiles());
        assertThat(registry.sources()).extracting(d -> d.sourceId().value())
                .containsExactly("ecfr-title45-hipaa", "nist-sp-800-53-r5-oscal");

        Map<String, String> reformatted = realFiles();
        reformatted.put("ecfr-title45-hipaa.yaml", "# a new comment\n"
                + reformatted.get("ecfr-title45-hipaa.yaml").replace("enabled: true\nowner: platform-team",
                        "owner:   platform-team\nenabled: true"));
        assertThat(SourceRegistryLoader.fromYaml(reformatted).hash()).isEqualTo(registry.hash());
    }

    @Test
    @Tag("ING-02")
    void ING02_theHipaaSourceRequestsOnlyTitle45Parts160And162And164() throws Exception {
        SourceDefinition ecfr = SourceRegistryLoader.fromYaml(realFiles()).sources().get(0);
        assertThat(ecfr.allow().allowedQueries()).containsExactlyInAnyOrder("part=160", "part=162", "part=164");
        assertThat(ecfr.requests()).extracting(r -> r.uri().getRawQuery())
                .containsExactlyInAnyOrder("part=160", "part=162", "part=164");
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(realFiles().get("ecfr-title45-hipaa.yaml")
                .replace("versions/title-45.json?part=164", "versions/title-45.json?part=170"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("SEC-10")
    void SEC10_unknownFieldsWildcardHostsOtherPortsAndMismatchedFileNamesFailStartup() throws Exception {
        String ecfr = realFiles().get("ecfr-title45-hipaa.yaml");
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr + "extraField: true\n")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("ecfr-title45-hipaa.yaml");
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr.replace("host: www.ecfr.gov",
                "host: \"*.ecfr.gov\"")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr.replace("port: 443", "port: 8443"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(ecfr.replace("enabled: true",
                "enabled: true\nenabled: false")))).as("duplicate key").isInstanceOf(IllegalArgumentException.class);
        Map<String, String> renamed = realFiles();
        renamed.put("other-name.yaml", renamed.remove("ecfr-title45-hipaa.yaml"));
        assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(renamed))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("file name");
    }

    @Test
    @Tag("NG-04")
    void NG04_aSourceWithAnyLicenseOtherThanUsGovernmentPublicDomainFailsStartup() throws Exception {
        String ecfr = realFiles().get("ecfr-title45-hipaa.yaml");
        for (String license : List.of("PROPRIETARY", "CC_BY_NC", "PAYWALLED", "")) {
            assertThatThrownBy(() -> SourceRegistryLoader.fromYaml(withEcfr(
                    ecfr.replace("license: PUBLIC_DOMAIN_US_GOV", "license: " + license))))
                    .as(license).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    @Tag("ARCH-11")
    void ARCH11_everySourceFileExplainsItsChoicesInReviewedComments() throws Exception {
        for (Map.Entry<String, String> file : realFiles().entrySet()) {
            List<String> comments = file.getValue().lines().filter(l -> l.startsWith("#")).toList();
            assertThat(comments.get(0)).as(file.getKey()).startsWith("# implements:");
            assertThat(comments.size()).as(file.getKey() + " explains why").isGreaterThanOrEqualTo(3);
        }
    }

    @Test
    @Tag("ING-01")
    void ING01_theClasspathLoaderFindsNoSourcesWhenNoneArePackagedHere() {
        assertThatThrownBy(SourceRegistryLoader::fromClasspath)
                .as("the adapters module packages no sources; an empty registry must fail, not run with nothing")
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Tag("SEC-10")
    void SEC10_aSourceFileNameFoundTwiceOnTheClasspathFailsInsteadOfOverwriting() {
        Map<String, String> files = new LinkedHashMap<>();
        SourceRegistryLoader.addUnique(files, "a.yaml", "one");
        assertThatThrownBy(() -> SourceRegistryLoader.addUnique(files, "a.yaml", "two"))
                .isInstanceOf(IllegalStateException.class).hasMessage("duplicate source file a.yaml");
        assertThat(files).containsEntry("a.yaml", "one");
    }
}
