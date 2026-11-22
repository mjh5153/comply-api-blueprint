package io.github.mjh5153.comply.ingestion.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-REGISTRY"})
class SourceRegistryTest {

    @Test
    @Tag("DEC-REGISTRY")
    void DECREGISTRY_theRegistryHashDependsOnContentNotOrderAndSourceIdsAreUnique() {
        SourceDefinition ecfr = SourceDefinitionTest.ecfr(List.of(SourceDefinitionTest.ecfr164()),
                SourceDefinitionTest.ECFR_ALLOW);
        SourceRegistry one = SourceRegistry.of(List.of(ecfr));
        SourceRegistry same = SourceRegistry.of(List.of(SourceDefinitionTest.ecfr(
                List.of(SourceDefinitionTest.ecfr164()), SourceDefinitionTest.ECFR_ALLOW)));
        assertThat(one.hash()).isEqualTo(same.hash());
        assertThat(one.hash().value()).startsWith("sha256:");

        SourceDefinition disabled = new SourceDefinition(ecfr.sourceId(), ecfr.authority(), false, ecfr.owner(),
                ecfr.cadence(), ecfr.freshnessPolicy(), ecfr.license(), ecfr.parser(), ecfr.maxRequestsPerMinute(),
                ecfr.mimeTypes(), ecfr.allow(), ecfr.requests());
        assertThat(SourceRegistry.of(List.of(disabled)).hash()).isNotEqualTo(one.hash());
        assertThat(SourceRegistry.of(List.of(disabled)).enabled()).isEmpty();

        assertThatThrownBy(() -> SourceRegistry.of(List.of(ecfr, ecfr)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate source");
    }
}
