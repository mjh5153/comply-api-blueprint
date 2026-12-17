package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.ingestion.domain.SourceDefinition;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class RegistryGeneratorTest {

    @Test
    @Tag("PERF-07")
    void PERF07_generatedSourcesUseOnlyReservedHostsAndLoadThroughTheRealLoader() {
        Scenario fifty = new Scenario("fifty", 50, 0.4, 2, 6, 0.05, false, null, null, null, List.of(), 900, null,
                true);
        List<SyntheticSource> sources = RegistryGenerator.sources(fifty, "t1");
        Map<String, String> files = RegistryGenerator.files(sources, 6);

        SourceRegistry registry = SourceRegistryLoader.fromYaml(files);

        assertThat(registry.enabled()).hasSize(50);
        assertThat(sources).allSatisfy(s -> assertThat(s.host()).matches("src-\\d{3}\\.perf\\.invalid"));
        assertThat(files.values()).noneMatch(yaml -> yaml.contains("ecfr.gov") || yaml.contains("githubusercontent"));
        assertThat(sources.stream().filter(s -> s.kind() == SourceKind.ECFR)).hasSize(20);
        assertThat(sources.stream().map(SyntheticSource::host).distinct()).hasSize(25);
        assertThat(registry.enabled()).extracting(SourceDefinition::maxRequestsPerMinute).containsOnly(6);
    }

    @Test
    @Tag("PERF-07")
    void PERF07_runTagsKeepSourceIdsUniqueAcrossRuns() {
        Scenario five = Scenario.load("smoke");
        assertThat(RegistryGenerator.sources(five, "a").get(0).sourceId())
                .isNotEqualTo(RegistryGenerator.sources(five, "b").get(0).sourceId());
    }
}
