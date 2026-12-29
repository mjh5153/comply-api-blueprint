package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Normalizer version 1 (RKG-1, spec §3): pinned vectors. */
@Implements({"RKG-17"})
class UnitTextTest {
    @Test
    @Tag("RKG-17")
    void RKG17_normalizerVersion1VectorsArePinned() {
        UnitText.Normalized n = UnitText.of("REQUIREMENT",
                "{\"designator\":\"(a)\",\"heading\":\"Access  Control.\",\"text\":\"A covered entity MUST—\\nlog.\"}");
        assertThat(n.text()).isEqualTo("access control a covered entity must log");
        assertThat(n.formatHash()).isEqualTo(ContentHash.of(
                "REQUIREMENT\naccess control a covered entity must log\n{\"designator\":\"(a)\"}"
                        .getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    @Tag("RKG-17")
    void RKG17_reflowAndCaseKeepTheFormatHashButADesignatorChangeDoesNot() {
        String a = "{\"designator\":\"(a)\",\"text\":\"Keep logs.\"}";
        String b = "{\"designator\":\"(a)\",\"text\":\"keep\\n  LOGS\"}";
        String c = "{\"designator\":\"(b)\",\"text\":\"Keep logs.\"}";
        assertThat(UnitText.of("REQUIREMENT", b).formatHash()).isEqualTo(UnitText.of("REQUIREMENT", a).formatHash());
        assertThat(UnitText.of("REQUIREMENT", c).formatHash()).isNotEqualTo(UnitText.of("REQUIREMENT", a).formatHash());
        assertThat(UnitText.of("REQUIREMENT", c).text()).isEqualTo(UnitText.of("REQUIREMENT", a).text());
    }

    @Test
    @Tag("RKG-17")
    void RKG17_nestedProseIsTextAndAnUnknownTopLevelKeyGivesNoNormalization() {
        UnitText.Normalized p = UnitText.of("PARAMETER",
                "{\"id\":\"p1\",\"guidelines\":[{\"prose\":\"Choose one.\"}],\"label\":\"x\"}");
        assertThat(p.text()).isEqualTo("choose one");
        UnitText.Normalized unknown = UnitText.of("REQUIREMENT", "{\"text\":\"a\",\"novel\":\"b\"}");
        assertThat(unknown.text()).isNull();
        assertThat(unknown.formatHash()).isNull();
    }

    @Test
    @Tag("RKG-17")
    void RKG17_everyRunOfNonLettersAndDigitsBecomesOneSpaceAndIsTrimmed() {
        assertThat(UnitText.normalize("  (a)—Foo,\t\n BAR_baz; 12.5 ‘x’  ")).isEqualTo("a foo bar baz 12 5 x");
        assertThat(UnitText.normalize("ﬁle  ①")).isEqualTo("file 1");
        assertThat(UnitText.normalize("—.—")).isEmpty();
    }

    @Test
    @Tag("RKG-17")
    void RKG17_aTextKeyNestedUnderAKnownNonTextKeyIsStillText() {
        UnitText.Normalized n = UnitText.of("PARAMETER", "{\"props\":{\"text\":\"Hidden Words\",\"n\":1.5},\"id\":\"p\"}");
        assertThat(n.text()).isEqualTo("hidden words");
        assertThat(n.formatHash()).isEqualTo(ContentHash.of(
                "PARAMETER\nhidden words\n{\"id\":\"p\",\"props\":{\"n\":1.5}}".getBytes(StandardCharsets.UTF_8)));
    }
}
