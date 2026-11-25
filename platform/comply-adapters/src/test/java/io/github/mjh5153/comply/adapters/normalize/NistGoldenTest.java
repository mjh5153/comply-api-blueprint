package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.oscal.OscalCatalogParser;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-02", "AC-04", "NORM-05", "NORM-06"})
class NistGoldenTest {
    private static NormalizedDocument excerpt() throws Exception {
        NormalizedDocument document = new NistRecordBuilder().build(new OscalCatalogParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("nist/catalog-excerpt.json"))), OscalParserContractTest.CONTEXT);
        new NetworkntCanonicalValidator().validate(ParserId.OSCAL_CATALOG_JSON, document);
        return document;
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test
    @Tag("TEST-02")
    @Tag("AC-04")
    @Tag("NORM-05")
    @Tag("NORM-06")
    void TEST02_AC04_NORM05_NORM06_thePinnedExcerptMatchesItsGoldenFile() throws Exception {
        Goldens.assertMatches("nist-catalog-excerpt.json", ParserId.OSCAL_CATALOG_JSON, excerpt());
    }

    @Test
    @Tag("NORM-05")
    @Tag("NORM-06")
    void NORM05_NORM06_controlsEnhancementsParametersAndPartsKeepTheirCitationsAndOwnProse() throws Exception {
        NormalizedDocument document = excerpt();

        assertThat(unit(document, "nist:catalog").parentLocator()).isNull();
        assertThat(unit(document, "nist:catalog").body()).containsEntry("oscal-version", "1.2.3")
                .containsEntry("version", "5.2.0");
        assertThat(unit(document, "nist:group/ac").parentLocator()).isEqualTo("nist:catalog");
        assertThat(unit(document, "nist:group/ac").body()).containsEntry("title", "Access Control");

        NormalizedUnit ac2 = unit(document, "nist:ac-2");
        assertThat(ac2.kind()).isEqualTo(UnitKind.CONTROL);
        assertThat(ac2.parentLocator()).isEqualTo("nist:group/ac");
        assertThat(ac2.body()).containsEntry("title", "Account Management").containsEntry("group", "ac")
                .containsEntry("withdrawn", false).doesNotContainKeys("parts", "params", "controls");

        assertThat(unit(document, "nist:ac-2/ac-02_odp.01").kind()).isEqualTo(UnitKind.PARAMETER);
        assertThat(unit(document, "nist:ac-2/ac-02_odp.01").parentLocator()).isEqualTo("nist:ac-2");

        NormalizedUnit item = unit(document, "nist:ac-2/ac-2_smt.a");
        assertThat(item.kind()).isEqualTo(UnitKind.PART);
        assertThat(item.parentLocator()).isEqualTo("nist:ac-2/ac-2_smt");
        assertThat(item.body()).containsEntry("prose",
                "Define and document the types of accounts allowed and specifically prohibited for use within the "
                        + "system;").doesNotContainKey("parts");
        assertThat(unit(document, "nist:ac-2/ac-2_obj.a").parentLocator()).isEqualTo("nist:ac-2/ac-2_obj");

        NormalizedUnit enhancement = unit(document, "nist:ac-2.1");
        assertThat(enhancement.kind()).isEqualTo(UnitKind.CONTROL_ENHANCEMENT);
        assertThat(enhancement.parentLocator()).isEqualTo("nist:ac-2");
        assertThat(enhancement.body()).containsEntry("title", "Automated System Account Management");

        assertThat(unit(document, "nist:ac-13").body()).containsEntry("withdrawn", true);

        assertThat(document.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-10-22T11:30:00Z")));
        assertThat(document.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(document.editionNote()).isNull();
    }
}
