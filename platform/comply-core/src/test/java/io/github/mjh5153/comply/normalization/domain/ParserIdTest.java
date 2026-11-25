package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ARCH-10"})
class ParserIdTest {
    @Test
    @Tag("ARCH-10")
    void ARCH10_eachSourceFormatHasItsOwnParserIdAndNoUniversalOneExists() {
        assertThat(ParserId.values()).containsExactly(ParserId.OSCAL_CATALOG_JSON, ParserId.ECFR_FULL_XML);
        assertThat(ParserId.fromWire("oscal-catalog-json")).contains(ParserId.OSCAL_CATALOG_JSON);
        assertThat(ParserId.fromWire("ecfr-full-xml")).contains(ParserId.ECFR_FULL_XML);
        assertThat(ParserId.fromWire("universal")).isEmpty();
        assertThat(ParserId.OSCAL_CATALOG_JSON.currentVersion()).isEqualTo(new ParserVersion(1));
        assertThat(ParserId.ECFR_FULL_XML.currentVersion()).isEqualTo(new ParserVersion(1));
        assertThat(UnitKind.DEFINITION.emittedBy(ParserId.OSCAL_CATALOG_JSON)).isFalse();
        assertThat(UnitKind.CONTROL.emittedBy(ParserId.ECFR_FULL_XML)).isFalse();
    }
}
