package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.ecfr.EcfrXmlParser;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.normalization.domain.HipaaRecordBuilder;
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

@Implements({"TEST-02", "AC-04", "NORM-08", "NORM-09"})
class HipaaGoldenTest {
    private static NormalizedDocument part(String part, String amendedOn) throws Exception {
        NormalizedDocument document = new HipaaRecordBuilder().build(new EcfrXmlParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("ecfr/part-" + part + ".xml"))),
                EcfrParserContractTest.context(part, amendedOn));
        new NetworkntCanonicalValidator().validate(ParserId.ECFR_FULL_XML, document);
        return document;
    }

    private static NormalizedUnit unit(NormalizedDocument document, String locator) {
        return document.units().stream().filter(u -> u.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test
    @Tag("TEST-02")
    @Tag("AC-04")
    @Tag("NORM-08")
    @Tag("NORM-09")
    void TEST02_AC04_NORM08_NORM09_eachPinnedPartMatchesItsGoldenFile() throws Exception {
        Goldens.assertMatches("hipaa-part-160.json", ParserId.ECFR_FULL_XML, part("160", "2026-11-19"));
        Goldens.assertMatches("hipaa-part-162.json", ParserId.ECFR_FULL_XML, part("162", "2026-05-26"));
        Goldens.assertMatches("hipaa-part-164.json", ParserId.ECFR_FULL_XML, part("164", "2026-11-19"));
    }

    @Test
    @Tag("NORM-08")
    @Tag("NORM-09")
    void NORM08_NORM09_partsSectionsAndParagraphsKeepTheirCitationsAndClassification() throws Exception {
        NormalizedDocument p160 = part("160", "2026-11-19");
        assertThat(unit(p160, "ecfr:45/160").body()).containsEntry("title", "45").containsEntry("part", "160")
                .containsEntry("heading", "PART 160—GENERAL ADMINISTRATIVE REQUIREMENTS");
        assertThat(unit(p160, "ecfr:45/160/A").body()).containsEntry("heading", "Subpart A—General Provisions");
        assertThat(unit(p160, "ecfr:45/160/A/160.103").body()).containsEntry("heading", "§ 160.103 Definitions.");
        assertThat(unit(p160, "ecfr:45/160/A/160.103(u1)").kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(unit(p160, "ecfr:45/160/A/160.103(u1)").body()).containsEntry("text",
                "Except as otherwise provided, the following definitions apply to this subchapter:");
        NormalizedUnit act = unit(p160, "ecfr:45/160/A/160.103(def:Act)");
        assertThat(act.kind()).isEqualTo(UnitKind.DEFINITION);
        assertThat(act.body()).containsEntry("term", "Act").containsEntry("text", "Act means the Social Security Act.");
        assertThat(unit(p160, "ecfr:45/160/A/160.103(cita)").kind()).isEqualTo(UnitKind.NOTE);
        assertThat(p160.units()).extracting(u -> u.body().get("text")).doesNotContain(
                "Link to an amendment published at 91 FR 74962, Nov. 19, 2026.");

        NormalizedDocument p162 = part("162", "2026-05-26");
        assertThat(unit(p162, "ecfr:45/162/A/162.100(u1)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(p162, "ecfr:45/162/A/162.103(def:Attachment-information)").body())
                .containsEntry("term", "Attachment information");
        assertThat(p162.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-05-26T00:00:00Z")));

        NormalizedDocument p164 = part("164", "2026-11-19");
        String safeguards = "ecfr:45/164/C/164.308";
        assertThat(unit(p164, "ecfr:45/164/A/164.104(a)").kind()).isEqualTo(UnitKind.APPLICABILITY);
        assertThat(unit(p164, "ecfr:45/164/A/164.104(a)(1)").body()).containsEntry("text", "A health plan.");
        assertThat(unit(p164, safeguards + "(a)").kind()).isEqualTo(UnitKind.REQUIREMENT);
        assertThat(unit(p164, safeguards + "(a)(1)").body()).containsEntry("implicit", true);
        NormalizedUnit management = unit(p164, safeguards + "(a)(1)(i)");
        assertThat(management.parentLocator()).isEqualTo(safeguards + "(a)(1)");
        assertThat(management.body()).containsEntry("designator", "(i)")
                .containsEntry("heading", "Standard: Security management process.");
        assertThat(unit(p164, safeguards + "(a)(1)(ii)(A)").parentLocator()).isEqualTo(safeguards + "(a)(1)(ii)");
        assertThat(unit(p164, "ecfr:45/164/D/164.404(a)").body()).containsEntry("text", "Standard");
        assertThat(unit(p164, "ecfr:45/164/D/164.404(a)(1)").body()).containsEntry("heading", "General rule.");
        assertThat(p164.sourceEffective())
                .isEqualTo(SourceEffectiveTime.known(Instant.parse("2026-11-19T00:00:00Z")));
        assertThat(p164.sourcePublished().value()).isInstanceOf(KnownOrUnknown.Unknown.class);
        assertThat(p164.editionNote()).isEqualTo(
                "eCFR editorial compilation; not the official legal edition");
    }
}
