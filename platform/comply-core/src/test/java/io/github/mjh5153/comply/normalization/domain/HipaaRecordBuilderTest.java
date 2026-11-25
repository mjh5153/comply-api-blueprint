package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlElement;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlNode;
import io.github.mjh5153.comply.normalization.domain.ParsedSource.XmlText;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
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

@Implements({"NORM-08", "NORM-09", "NORM-10", "FR-04"})
class HipaaRecordBuilderTest {
    private static final BuildContext DATED = new BuildContext(SourceId.of("ecfr-title45-hipaa"), "part-164",
            SourcePublishedTime.known(Instant.parse("2026-11-19T00:00:00Z")));

    private static XmlElement el(String name, Map<String, String> attributes, Object... children) {
        List<XmlNode> nodes = new ArrayList<>();
        for (Object child : children) {
            nodes.add(child instanceof String text ? new XmlText(text) : (XmlNode) child);
        }
        return new XmlElement(name, attributes, nodes);
    }

    private static XmlElement el(String name, Object... children) {
        return el(name, Map.of(), children);
    }

    private static XmlElement div(String name, String n, String type, Object... children) {
        Map<String, String> attributes = new LinkedHashMap<>();
        if (n != null) {
            attributes.put("N", n);
        }
        attributes.put("TYPE", type);
        return el(name, attributes, children);
    }

    private static XmlElement i(String text) {
        return el("I", text);
    }

    static ParsedSource.XmlDocument part164() {
        XmlElement definitions = div("DIV8", "164.103", "SECTION", el("HEAD", "§ 164.103 Definitions."),
                el("P", "As used in this part, the following terms have the following meanings:"),
                el("P", i("Common control"), " means that an entity has the power to influence another."),
                el("P", i("Plan sponsor:"), " (1) Means a sponsor of a plan."),
                el("P", "(i) Includes a plan administrator."),
                el("P", "(2) Does not include an insurer."),
                el("CITA", Map.of("TYPE", "N"), "[68 FR 8374, Feb. 20, 2003]"));
        XmlElement applicability = div("DIV8", "164.104", "SECTION", el("HEAD", "§ 164.104 Applicability."),
                el("P", "(a) Except as otherwise provided, the standards apply to the following entities:"),
                el("P", "(1) A health plan."));
        XmlElement safeguards = div("DIV8", "164.308", "SECTION", el("HEAD", "§ 164.308 Administrative safeguards."),
                el("XREF", "Link to an amendment published at 91 FR 1."),
                el("P", "(a) A covered entity or business associate must, in accordance with § 164.306:"),
                el("P", "(1)(i) ", i("Standard: Security management process."), " Implement policies and procedures."),
                el("P", "(ii) ", i("Implementation specifications:")),
                el("P", "(A) ", i("Risk analysis (Required)."), " Conduct an accurate assessment."),
                el("P", "(2) ", i("Standard: Assigned security responsibility."), " Identify the security official."),
                el("P", "(b) ", i("Implementation specification: Timeliness."), " Except as provided in § 164.412, notify."),
                el("P", "(c) ", i("Standard"), "—(1) ", i("General rule."), " A covered entity shall notify."),
                el("P", "(2) ", el("E", Map.of("T", "03"), "Exception."), " A notice is not required here."),
                el("NOTE", "Editorial note: example."),
                el("CITA", Map.of("TYPE", "N"), "[68 FR 8376, Feb. 20, 2003]"));
        XmlElement loose = div("DIV8", "164.999", "SECTION", el("HEAD", "§ 164.999 Example."),
                el("P", "This undesignated text applies to covered entities."),
                el("EXTRACT", el("P", "(a) quoted text")));
        XmlElement root = div("DIV5", "164", "PART", el("HEAD", "PART 164—SECURITY AND PRIVACY"),
                el("AUTH", el("HED", "Authority:"), el("PSPACE", "42 U.S.C. 1302(a).")),
                div("DIV6", "A", "SUBPART", el("HEAD", "Subpart A—General Provisions"), definitions, applicability),
                div("DIV6", "C", "SUBPART", el("HEAD", "Subpart C—Security Standards"),
                        div("DIV7", null, "SUBJGRP", safeguards)),
                loose);
        return new ParsedSource.XmlDocument(root);
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    private static NormalizationFailure failureOf(ParsedSource source) {
        try {
            new HipaaRecordBuilder().build(source, DATED);
            throw new AssertionError("expected a failure");
        } catch (NormalizationException e) {
            return e.failure();
        }
    }

    @Test
    @Tag("NORM-08")
    void NORM08_locatorsFollowTitlePartSubpartSectionAndTheParagraphPath() throws Exception {
        NormalizedDocument document = new HipaaRecordBuilder().build(part164(), DATED);

        String a = "ecfr:45/164/A/";
        String c = "ecfr:45/164/C/164.308";
        assertThat(document.units()).extracting(NormalizedUnit::locator).containsExactly("ecfr:45/164",
                "ecfr:45/164/A", a + "164.103", a + "164.103(u1)", a + "164.103(def:Common-control)",
                a + "164.103(def:Plan-sponsor)", a + "164.103(def:Plan-sponsor)(1)",
                a + "164.103(def:Plan-sponsor)(1)(i)", a + "164.103(def:Plan-sponsor)(2)", a + "164.103(cita)",
                a + "164.104", a + "164.104(a)", a + "164.104(a)(1)", "ecfr:45/164/C", c, c + "(a)", c + "(a)(1)",
                c + "(a)(1)(i)", c + "(a)(1)(ii)", c + "(a)(1)(ii)(A)", c + "(a)(2)", c + "(b)", c + "(c)",
                c + "(c)(1)", c + "(c)(2)", c + "(note1)", c + "(cita)", "ecfr:45/164/164.999",
                "ecfr:45/164/164.999(u1)", "ecfr:45/164/164.999(u2)");
        assertThat(unit(document, c + "(a)(1)(ii)(A)").parentLocator()).isEqualTo(c + "(a)(1)(ii)");
        assertThat(unit(document, c + "(a)(2)").parentLocator()).isEqualTo(c + "(a)");
        assertThat(unit(document, c + "(a)(2)").ordinal()).isEqualTo(2);
        assertThat(unit(document, a + "164.103(def:Plan-sponsor)(1)(i)").parentLocator())
                .isEqualTo(a + "164.103(def:Plan-sponsor)(1)");
        assertThat(unit(document, a + "164.103(cita)").ordinal()).isEqualTo(4);
        assertThat(unit(document, c + "(a)(1)").body()).containsEntry("implicit", true).containsEntry("text", "")
                .containsEntry("designator", "(1)");
        assertThat(unit(document, c + "(a)(1)(i)").body())
                .containsEntry("heading", "Standard: Security management process.")
                .containsEntry("text", "Standard: Security management process. Implement policies and procedures.");
        assertThat(unit(document, c + "(c)").body()).containsEntry("text", "Standard");
        assertThat(unit(document, c + "(c)(1)").body()).containsEntry("heading", "General rule.")
                .containsEntry("text", "General rule. A covered entity shall notify.");
        assertThat(unit(document, "ecfr:45/164/164.999(u2)").body()).containsEntry("text", "(a) quoted text")
                .doesNotContainKey("designator");
        assertThat(unit(document, "ecfr:45/164").body()).containsEntry("title", "45").containsEntry("part", "164")
                .containsEntry("authority", "Authority: 42 U.S.C. 1302(a).");
        assertThat(unit(document, a + "164.103(def:Plan-sponsor)").body()).containsEntry("term", "Plan sponsor");
    }

    @Test
    @Tag("NORM-09")
    void NORM09_eachParagraphIsClassifiedByTheFixedRuleTable() throws Exception {
        NormalizedDocument document = new HipaaRecordBuilder().build(part164(), DATED);
        String a = "ecfr:45/164/A/";
        String c = "ecfr:45/164/C/164.308";

        assertThat(unit(document, a + "164.103(u1)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(document, a + "164.103(def:Common-control)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(document, a + "164.103(def:Plan-sponsor)(2)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(document, a + "164.104(a)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(document, a + "164.104(a)(1)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(document, c + "(a)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(document, c + "(a)(1)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(document, c + "(a)(1)(ii)(A)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(document, c + "(b)").kind()).isEqualTo(UnitKind.EXCEPTION);
        assertThat(unit(document, c + "(c)(2)").kind()).isEqualTo(UnitKind.EXCEPTION);
        assertThat(unit(document, c + "(c)(2)").body()).containsEntry("heading", "Exception.");
        assertThat(unit(document, c + "(note1)").kind()).isEqualTo(UnitKind.NOTE);
        assertThat(unit(document, c + "(note1)").body()).containsEntry("element", "NOTE");
        assertThat(unit(document, c + "(cita)").body()).containsEntry("element", "CITA")
                .containsEntry("text", "[68 FR 8376, Feb. 20, 2003]");
        assertThat(unit(document, "ecfr:45/164/164.999(u1)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(document, "ecfr:45/164/164.999(u2)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(document.units()).extracting(NormalizedUnit::kind)
                .allMatch(kind -> kind.emittedBy(ParserId.ECFR_FULL_XML));
    }

    @Test
    @Tag("NORM-10")
    void NORM10_theAmendmentDateIsTheAsOfDateAndEveryRunCarriesTheEditionNote() throws Exception {
        NormalizedDocument dated = new HipaaRecordBuilder().build(part164(), DATED);
        NormalizedDocument undated = new HipaaRecordBuilder().build(part164(), new BuildContext(
                SourceId.of("ecfr-title45-hipaa"), "part-164", SourcePublishedTime.unknown("no amendment date")));

        assertThat(dated.sourceEffective()).isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(dated.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(undated.sourceEffective().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(dated.editionNote()).isEqualTo("eCFR editorial compilation; not the official legal edition");
        assertThat(undated.editionNote()).isEqualTo(NormalizedDocument.ECFR_EDITION_NOTE);
    }

    @Test
    @Tag("FR-04")
    void FR04_theHipaaBuilderIsDeterministicAndRejectsAnythingButAPartTree() throws Exception {
        HipaaRecordBuilder builder = new HipaaRecordBuilder();

        assertThat(builder.id()).isEqualTo(ParserId.ECFR_FULL_XML);
        assertThat(builder.build(part164(), DATED)).isEqualTo(builder.build(part164(), DATED));
        assertThat(failureOf(new ParsedSource.JsonDocument(Map.of()))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(new ParsedSource.XmlDocument(div("DIV6", "A", "SUBPART"))))
                .isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(new ParsedSource.XmlDocument(div("DIV5", "164", "PART",
                div("DIV8", null, "SECTION", el("HEAD", "§ x")))))).isEqualTo(NormalizationFailure.PARSE_ERROR);
    }
}
