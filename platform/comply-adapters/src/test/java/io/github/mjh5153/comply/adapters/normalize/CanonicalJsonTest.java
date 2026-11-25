package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-04", "TEST-02"})
class CanonicalJsonTest {
    private static NormalizedDocument document(Map<String, Object> body) {
        return new NormalizedDocument(List.of(
                new NormalizedUnit("nist:catalog", null, 1, UnitKind.PART, Map.of("name", "catalog", "uuid", "u")),
                new NormalizedUnit("nist:ac-1", "nist:catalog", 1, UnitKind.CONTROL, body)),
                SourcePublishedTime.unknown("catalog states no published time"),
                SourceEffectiveTime.known(Instant.parse("2026-10-22T11:30:00Z")), null);
    }

    @Test
    @Tag("FR-04")
    @Tag("TEST-02")
    void FR04_TEST02_theCanonicalFormIsTheSameWhateverTheInsertionOrder() {
        Map<String, Object> first = new LinkedHashMap<>();
        first.put("title", "Policy");
        first.put("id", "ac-1");
        first.put("withdrawn", false);
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("withdrawn", false);
        second.put("id", "ac-1");
        second.put("title", "Policy");

        String a = CanonicalJson.pretty(CanonicalJson.document(ParserId.OSCAL_CATALOG_JSON, document(first)));
        String b = CanonicalJson.pretty(CanonicalJson.document(ParserId.OSCAL_CATALOG_JSON, document(second)));

        assertThat(a).isEqualTo(b).endsWith("}\n").doesNotContain("\r");
        assertThat(a).contains("\"canonicalSchemaVersion\" : \"canonical/1\"")
                .contains("\"sourceEffective\" : {\n      \"known\" : true,\n      \"value\" : \"2026-10-22T11:30:00Z\"")
                .contains("\"reason\" : \"catalog states no published time\"")
                .contains("\"parentLocator\" : null");
        assertThat(a.indexOf("\"id\"")).isLessThan(a.indexOf("\"title\"")).isLessThan(a.indexOf("\"withdrawn\""));
        assertThat(CanonicalJson.compact(Map.of("b", 1, "a", List.of("x")))).isEqualTo("{\"a\":[\"x\"],\"b\":1}");
    }
}
