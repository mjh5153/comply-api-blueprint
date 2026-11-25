package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.ecfr.EcfrXmlParser;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.HipaaRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-05", "FR-04"})
class EcfrParserContractTest {
    static BuildContext context(String part, String amendedOn) {
        return new BuildContext(SourceId.of("ecfr-title45-hipaa"), "part-" + part,
                SourcePublishedTime.known(Instant.parse(amendedOn + "T00:00:00Z")));
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    @Tag("TEST-05")
    @Tag("FR-04")
    void TEST05_FR04_theEcfrParserMeetsTheSourceAdapterContract() throws Exception {
        BuildContext context = context("164", "2026-11-19");
        NormalizedDocument document = ParserContract.assertValid(new EcfrXmlParser(), new HipaaRecordBuilder(),
                context, Fixtures.bytes("ecfr/part-164.xml"));

        assertThat(document.units()).extracting(NormalizedUnit::locator).contains("ecfr:45/164", "ecfr:45/164/A",
                "ecfr:45/164/A/164.104", "ecfr:45/164/C/164.308", "ecfr:45/164/C/164.308(a)(1)(i)",
                "ecfr:45/164/D/164.404(a)(1)");
        ParserContract.assertRejects(new EcfrXmlParser(), new HipaaRecordBuilder(), context,
                utf8("<DIV5 N=\"164\" TYPE=\"PART\">"), NormalizationFailure.PARSE_ERROR);
        ParserContract.assertRejects(new EcfrXmlParser(), new HipaaRecordBuilder(), context,
                utf8("<DIV6 N=\"A\" TYPE=\"SUBPART\"/>"), NormalizationFailure.PARSE_ERROR);
        ParserContract.assertRejects(new EcfrXmlParser(), new HipaaRecordBuilder(), context,
                utf8("<!DOCTYPE DIV5 [<!ENTITY x \"y\">]><DIV5 N=\"164\" TYPE=\"PART\">&x;</DIV5>"),
                NormalizationFailure.XML_FORBIDDEN_CONSTRUCT);
    }
}
