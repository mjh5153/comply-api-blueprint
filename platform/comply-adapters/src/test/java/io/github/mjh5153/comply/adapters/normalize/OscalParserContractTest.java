package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.oscal.OscalCatalogParser;
import io.github.mjh5153.comply.normalization.domain.BuildContext;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"TEST-05", "FR-04"})
class OscalParserContractTest {
    static final BuildContext CONTEXT = new BuildContext(SourceId.of("nist-sp-800-53-r5-oscal"), "catalog",
            SourcePublishedTime.unknown("a direct fetch states no time"));

    @Test
    @Tag("TEST-05")
    @Tag("FR-04")
    void TEST05_FR04_theOscalParserMeetsTheSourceAdapterContract() throws Exception {
        NormalizedDocument document = ParserContract.assertValid(new OscalCatalogParser(), new NistRecordBuilder(),
                CONTEXT, Fixtures.bytes("nist/catalog-excerpt.json"));

        assertThat(document.units()).extracting(NormalizedUnit::locator)
                .contains("nist:catalog", "nist:group/ac", "nist:ac-1", "nist:ac-2", "nist:ac-2.1", "nist:ac-13");
        ParserContract.assertRejects(new OscalCatalogParser(), new NistRecordBuilder(), CONTEXT,
                "{\"catalog\":".getBytes(StandardCharsets.UTF_8), NormalizationFailure.PARSE_ERROR);
        ParserContract.assertRejects(new OscalCatalogParser(), new NistRecordBuilder(), CONTEXT,
                "{\"catalog\":{}}".getBytes(StandardCharsets.UTF_8), NormalizationFailure.SCHEMA_INVALID);
    }
}
