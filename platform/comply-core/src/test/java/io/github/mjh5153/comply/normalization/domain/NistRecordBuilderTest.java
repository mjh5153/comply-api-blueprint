package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-05", "NORM-06", "FR-04", "ARCH-10"})
class NistRecordBuilderTest {
    private static final BuildContext CONTEXT = new BuildContext(SourceId.of("nist-sp-800-53-r5-oscal"), "catalog",
            SourcePublishedTime.unknown("not used by the NIST builder"));

    private static Map<String, Object> map(Object... keysAndValues) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            result.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return result;
    }

    private static ParsedSource.JsonDocument catalog() {
        Map<String, Object> enhancement = map("id", "ac-2.1", "class", "SP800-53-enhancement", "title",
                "Automated System Account Management", "parts", List.of(map("id", "ac-2.1_smt", "name", "statement",
                        "prose", "Support the management of system accounts.")));
        Map<String, Object> ac2 = map("id", "ac-2", "class", "SP800-53", "title", "Account Management",
                "params", List.of(map("id", "ac-02_odp.01", "props", List.of(map("name", "label", "value",
                        "AC-02_ODP[01]")), "guidelines", List.of(map("prose", "prerequisites are defined;")))),
                "props", List.of(map("name", "label", "value", "AC-2"), map("name", "sort-id", "value", "ac-02")),
                "links", List.of(map("href", "#ac-3", "rel", "related")),
                "parts", List.of(
                        map("id", "ac-2_smt", "name", "statement", "parts", List.of(
                                map("id", "ac-2_smt.a", "name", "item", "prose", "Define and document the types."),
                                map("id", "ac-2_smt.b", "name", "item", "prose", "Assign account managers."))),
                        map("id", "ac-2_asm-examine", "name", "assessment-method", "parts", List.of(
                                map("name", "assessment-objects", "prose", "Access control policy"),
                                map("name", "assessment-objects", "prose", "system security plan")))),
                "controls", List.of(enhancement));
        Map<String, Object> ac13 = map("id", "ac-13", "class", "SP800-53", "title", "Supervision and Review",
                "props", List.of(map("name", "status", "value", "withdrawn")),
                "links", List.of(map("href", "#ac-2", "rel", "incorporated-into")));
        Map<String, Object> group = map("id", "ac", "class", "family", "title", "Access Control",
                "controls", List.of(ac2, ac13));
        Map<String, Object> metadata = map("title", "NIST SP 800-53 Rev 5", "last-modified",
                "2026-10-22T07:30:00-04:00", "version", "5.2.0", "oscal-version", "1.2.3", "remarks", null,
                "revision", new BigDecimal("5"));
        return new ParsedSource.JsonDocument(map("catalog", map("uuid", "b0c7a8d6-0000-4000-8000-000000000001",
                "metadata", metadata, "groups", List.of(group))));
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test
    @Tag("NORM-05")
    @Tag("NORM-06")
    void NORM05_NORM06_controlsParamsLinksAndThePartsTreeAreKeptWithProsePerPart() throws Exception {
        NormalizedDocument document = new NistRecordBuilder().build(catalog(), CONTEXT);

        assertThat(document.units()).extracting(NormalizedUnit::locator).containsExactly("nist:catalog",
                "nist:group/ac", "nist:ac-2", "nist:ac-2/ac-02_odp.01", "nist:ac-2/ac-2_smt", "nist:ac-2/ac-2_smt.a",
                "nist:ac-2/ac-2_smt.b", "nist:ac-2/ac-2_asm-examine",
                "nist:ac-2/ac-2_asm-examine/~assessment-objects.1",
                "nist:ac-2/ac-2_asm-examine/~assessment-objects.2", "nist:ac-2.1", "nist:ac-2.1/ac-2.1_smt",
                "nist:ac-13");
        assertThat(document.units()).extracting(NormalizedUnit::parentLocator).containsExactly(null, "nist:catalog",
                "nist:group/ac", "nist:ac-2", "nist:ac-2", "nist:ac-2/ac-2_smt", "nist:ac-2/ac-2_smt", "nist:ac-2",
                "nist:ac-2/ac-2_asm-examine", "nist:ac-2/ac-2_asm-examine", "nist:ac-2", "nist:ac-2.1",
                "nist:group/ac");
        assertThat(document.units()).extracting(NormalizedUnit::kind).containsExactly(UnitKind.PART, UnitKind.PART,
                UnitKind.CONTROL, UnitKind.PARAMETER, UnitKind.PART, UnitKind.PART, UnitKind.PART, UnitKind.PART,
                UnitKind.PART, UnitKind.PART, UnitKind.CONTROL_ENHANCEMENT, UnitKind.PART, UnitKind.CONTROL);
        assertThat(document.units()).extracting(NormalizedUnit::ordinal).containsExactly(1, 1, 1, 1, 2, 1, 2, 3, 1,
                2, 4, 1, 2);

        NormalizedUnit ac2 = unit(document, "nist:ac-2");
        assertThat(ac2.body()).containsEntry("id", "ac-2").containsEntry("title", "Account Management")
                .containsEntry("withdrawn", false).containsEntry("group", "ac")
                .doesNotContainKeys("params", "parts", "controls");
        assertThat(ac2.body().get("links")).isEqualTo(List.of(Map.of("href", "#ac-3", "rel", "related")));
        assertThat(unit(document, "nist:ac-13").body()).containsEntry("withdrawn", true);
        assertThat(unit(document, "nist:ac-2/ac-02_odp.01").body().get("guidelines"))
                .isEqualTo(List.of(Map.of("prose", "prerequisites are defined;")));
        assertThat(unit(document, "nist:ac-2/ac-2_smt").body()).doesNotContainKeys("prose", "parts");
        assertThat(unit(document, "nist:ac-2/ac-2_smt.a").body()).containsEntry("prose",
                "Define and document the types.");
        assertThat(unit(document, "nist:ac-2/ac-2_smt.b").body()).containsEntry("prose", "Assign account managers.");
        assertThat(unit(document, "nist:catalog").body()).containsEntry("name", "catalog")
                .containsEntry("version", "5.2.0").containsEntry("oscal-version", "1.2.3")
                .doesNotContainKeys("remarks", "revision");
        assertThat(document.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-10-22T11:30:00Z")));
        assertThat(document.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(document.editionNote()).isNull();
    }

    /** The published catalog's PM family carries an overview part (pm_ovw); found by the P5b dev ingestion. */
    @Test
    @Tag("NORM-05")
    @Tag("NORM-06")
    void NORM05_NORM06_aGroupsPartsBecomeChildPartUnitsAndLeaveTheGroupBody() throws Exception {
        Map<String, Object> pm1 = map("id", "pm-1", "class", "SP800-53", "title", "Information Security Program Plan");
        Map<String, Object> group = map("id", "pm", "class", "family", "title", "Program Management",
                "parts", List.of(map("id", "pm_ovw", "name", "overview", "title", "Program Management Controls",
                        "prose", "Program management controls are implemented at the organization level.")),
                "controls", List.of(pm1));
        NormalizedDocument document = new NistRecordBuilder().build(new ParsedSource.JsonDocument(map("catalog",
                map("uuid", "b0c7a8d6-0000-4000-8000-000000000002", "metadata", map(), "groups", List.of(group)))),
                CONTEXT);

        assertThat(document.units()).extracting(NormalizedUnit::locator).containsExactly("nist:catalog",
                "nist:group/pm", "nist:group/pm/pm_ovw", "nist:pm-1");
        assertThat(document.units()).extracting(NormalizedUnit::parentLocator).containsExactly(null, "nist:catalog",
                "nist:group/pm", "nist:group/pm");
        assertThat(document.units()).extracting(NormalizedUnit::kind).containsExactly(UnitKind.PART, UnitKind.PART,
                UnitKind.PART, UnitKind.CONTROL);
        assertThat(document.units()).extracting(NormalizedUnit::ordinal).containsExactly(1, 1, 1, 2);
        assertThat(unit(document, "nist:group/pm").body()).containsEntry("name", "group")
                .containsEntry("title", "Program Management").doesNotContainKeys("parts", "controls", "groups");
        assertThat(unit(document, "nist:group/pm/pm_ovw").body()).containsEntry("name", "overview")
                .containsEntry("prose", "Program management controls are implemented at the organization level.")
                .doesNotContainKey("parts");
        assertThat(unit(document, "nist:pm-1").body()).containsEntry("group", "pm");
    }

    @Test
    @Tag("ARCH-10")
    @Tag("FR-04")
    void ARCH10_FR04_theNistBuilderIsDeterministicAndAcceptsOnlyAnOscalCatalogTree() throws Exception {
        NistRecordBuilder builder = new NistRecordBuilder();

        assertThat(builder.id()).isEqualTo(ParserId.OSCAL_CATALOG_JSON);
        assertThat(builder.build(catalog(), CONTEXT)).isEqualTo(builder.build(catalog(), CONTEXT));
        assertThatThrownBy(() -> builder.build(new ParsedSource.XmlDocument(new ParsedSource.XmlElement("DIV5",
                Map.of(), List.of())), CONTEXT)).isInstanceOf(NormalizationException.class)
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThatThrownBy(() -> builder.build(new ParsedSource.JsonDocument(map("profile", map())), CONTEXT))
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThatThrownBy(() -> builder.build(new ParsedSource.JsonDocument(map("catalog", map("uuid", "u",
                "metadata", map("last-modified", "yesterday")))), CONTEXT))
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThatThrownBy(() -> builder.build(new ParsedSource.JsonDocument(map("catalog", map("uuid", "u",
                "metadata", map(), "controls", List.of(map("id", "ac-1", "title", "x"), map("id", "ac-1", "title",
                        "y"))))), CONTEXT))
                .extracting(e -> ((NormalizationException) e).failure()).isEqualTo(NormalizationFailure.UNIT_INVALID);
    }
}
