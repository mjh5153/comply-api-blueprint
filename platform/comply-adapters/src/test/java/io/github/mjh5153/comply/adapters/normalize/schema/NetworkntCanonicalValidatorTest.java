package io.github.mjh5153.comply.adapters.normalize.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-05", "NORM-05"})
class NetworkntCanonicalValidatorTest {
    private static final NetworkntCanonicalValidator VALIDATOR = new NetworkntCanonicalValidator();
    private static final SourceEffectiveTime AS_OF = SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z"));

    private static NormalizedDocument nist(NormalizedUnit... extra) {
        List<NormalizedUnit> units = new ArrayList<>(List.of(
                new NormalizedUnit("nist:catalog", null, 1, UnitKind.PART, Map.of("name", "catalog", "uuid", "u")),
                new NormalizedUnit("nist:ac-1", "nist:catalog", 1, UnitKind.CONTROL,
                        Map.of("id", "ac-1", "title", "Policy and Procedures", "withdrawn", false)),
                new NormalizedUnit("nist:ac-1/ac-01_odp.01", "nist:ac-1", 1, UnitKind.PARAMETER,
                        Map.of("id", "ac-01_odp.01")),
                new NormalizedUnit("nist:ac-1/ac-1_smt", "nist:ac-1", 2, UnitKind.PART,
                        Map.of("id", "ac-1_smt", "name", "statement"))));
        units.addAll(List.of(extra));
        return new NormalizedDocument(units, SourcePublishedTime.unknown("none"), AS_OF, null);
    }

    private static NormalizedDocument hipaa(String editionNote, NormalizedUnit... extra) {
        String s = "ecfr:45/164/C/164.308";
        List<NormalizedUnit> units = new ArrayList<>(List.of(
                new NormalizedUnit("ecfr:45/164", null, 1, UnitKind.PART, Map.of("title", "45", "part", "164")),
                new NormalizedUnit("ecfr:45/164/C", "ecfr:45/164", 1, UnitKind.SUBPART, Map.of("subpart", "C")),
                new NormalizedUnit(s, "ecfr:45/164/C", 1, UnitKind.SECTION,
                        Map.of("section", "164.308", "heading", "§ 164.308 Administrative safeguards.")),
                new NormalizedUnit(s + "(a)", s, 1, UnitKind.REQUIREMENT, Map.of("designator", "(a)", "text", "x")),
                new NormalizedUnit(s + "(a)(1)", s + "(a)", 1, UnitKind.REQUIREMENT,
                        Map.of("designator", "(1)", "text", "", "implicit", true)),
                new NormalizedUnit(s + "(cita)", s, 2, UnitKind.NOTE, Map.of("element", "CITA", "text", "[68 FR]"))));
        units.addAll(List.of(extra));
        return new NormalizedDocument(units, SourcePublishedTime.unknown("eCFR states no publication time"), AS_OF,
                editionNote);
    }

    private static NormalizationFailure failure(ParserId parser, NormalizedDocument document) {
        try {
            VALIDATOR.validate(parser, document);
            return null;
        } catch (NormalizationException e) {
            return e.failure();
        }
    }

    @Test
    @Tag("FR-05")
    void FR05_wellFormedNistAndHipaaDocumentsPass() {
        assertThatCode(() -> VALIDATOR.validate(ParserId.OSCAL_CATALOG_JSON, nist())).doesNotThrowAnyException();
        assertThatCode(() -> VALIDATOR.validate(ParserId.ECFR_FULL_XML, hipaa(NormalizedDocument.ECFR_EDITION_NOTE)))
                .doesNotThrowAnyException();
    }

    /** The published catalog's PM family carries an overview part; P5b dev ingestion failed UNIT_INVALID on it. */
    @Test
    @Tag("FR-05")
    @Tag("NORM-05")
    void FR05_NORM05_theNistBuildersUnitsForAGroupWithAnOverviewPartPass() throws Exception {
        Map<String, Object> group = new LinkedHashMap<>();
        group.put("id", "pm");
        group.put("class", "family");
        group.put("title", "Program Management");
        group.put("parts", List.of(Map.of("id", "pm_ovw", "name", "overview", "title", "Program Management Controls",
                "prose", "Program management controls are implemented at the organization level.")));
        group.put("controls", List.of(Map.of("id", "pm-1", "class", "SP800-53", "title",
                "Information Security Program Plan")));
        NormalizedDocument document = new NistRecordBuilder().build(new ParsedSource.JsonDocument(Map.of("catalog",
                Map.of("uuid", "b0c7a8d6-0000-4000-8000-000000000002", "metadata", Map.of(), "groups",
                        List.of(group)))), new BuildContext(SourceId.of("nist-sp-800-53-r5-oscal"), "catalog",
                SourcePublishedTime.unknown("a direct fetch states no time")));

        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, document)).isNull();
    }

    @Test
    @Tag("FR-05")
    void FR05_aUnitThatBreaksItsSchemaFailsUnitInvalid() {
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, nist(new NormalizedUnit("nist:ac-2", "nist:catalog", 2,
                UnitKind.CONTROL, Map.of("id", "ac-2", "withdrawn", false))))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, nist(new NormalizedUnit("ecfr:45/1", "nist:catalog", 2,
                UnitKind.PART, Map.of("name", "x"))))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.ECFR_FULL_XML, hipaa(NormalizedDocument.ECFR_EDITION_NOTE,
                new NormalizedUnit("ecfr:45/164/C/164.308(b)", "ecfr:45/164/C/164.308", 3, UnitKind.REQUIREMENT,
                        Map.of("designator", "(b)", "text", "")))))
                .isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.ECFR_FULL_XML, hipaa(NormalizedDocument.ECFR_EDITION_NOTE,
                new NormalizedUnit("ecfr:45/164/C/164.308(c)", "ecfr:45/164/C/164.308", 3, UnitKind.REQUIREMENT,
                        Map.of("designator", "c", "text", "y")))))
                .isEqualTo(NormalizationFailure.UNIT_INVALID);
    }

    @Test
    @Tag("FR-05")
    void FR05_aKindTheParserMayNotEmitOrAMissingEditionNoteFailsUnitInvalid() {
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, nist(new NormalizedUnit("nist:x", "nist:catalog", 2,
                UnitKind.REQUIREMENT, Map.of("text", "x"))))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.ECFR_FULL_XML, hipaa(null))).isEqualTo(NormalizationFailure.UNIT_INVALID);
        assertThat(failure(ParserId.OSCAL_CATALOG_JSON, new NormalizedDocument(nist().units(),
                SourcePublishedTime.unknown("none"), AS_OF, NormalizedDocument.ECFR_EDITION_NOTE)))
                .isEqualTo(NormalizationFailure.UNIT_INVALID);
    }
}
