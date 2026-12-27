package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-12", "RKG-13", "RKG-14"})
class MembershipCheckTest {
    static final UUID CRAWLER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    static final UUID COPY_1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    static final UUID COPY_2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");

    static ContentHash h(String s) {
        return ContentHash.of(s.getBytes(StandardCharsets.UTF_8));
    }

    static CatalogUnit crawler(String locator, String body) {
        return new CatalogUnit(locator, CRAWLER, h(body));
    }

    static CatalogUnit copy(UUID run, String locator, String body) {
        return new CatalogUnit(locator, run, h(body), true);
    }

    @Test
    @Tag("RKG-12")
    void RKG12_aCopyIdenticalToTheCrawlerStays() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1"), crawler("x/2", "x2"), copy(COPY_1, "x/1", "x1"));

        MembershipCheck.Result r = MembershipCheck.check(units, CRAWLER);

        assertThat(r.refused()).isFalse();
        assertThat(r.droppedCopyRuns()).isEmpty();
        assertThat(r.units()).containsExactlyElementsOf(units);
    }

    @Test
    @Tag("RKG-12")
    void RKG12_aCrawlerOnlyCatalogIsUnchanged() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1"), new CatalogUnit("x/1", COPY_1, h("other")));

        MembershipCheck.Result r = MembershipCheck.check(units, null);

        assertThat(r.units()).containsExactlyElementsOf(units);
        assertThat(r.droppedCopyRuns()).isEmpty();
    }

    @Test
    @Tag("RKG-13")
    void RKG13_theDraftsOwnStaleCopyIsRefusedWithEachStaleCitation() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1-new"), copy(COPY_1, "x/2", "x2"),
                copy(COPY_1, "x/1", "x1"));

        MembershipCheck.Result r = MembershipCheck.check(units, COPY_1);

        assertThat(r.refused()).isTrue();
        assertThat(r.staleCitations()).containsExactly(
                new MembershipCheck.StaleCitation(COPY_1, "x/1", h("x1"), h("x1-new")),
                new MembershipCheck.StaleCitation(COPY_1, "x/2", h("x2"), null));
        assertThat(r.droppedCopyRuns()).isEmpty();
        assertThat(r.units()).containsExactly(crawler("x/1", "x1-new"));
    }

    @Test
    @Tag("RKG-14")
    void RKG14_anotherStaleCopyIsDroppedInRunIdOrder() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1-new"), copy(COPY_2, "x/1", "x1"),
                copy(COPY_1, "x/1", "x1"), crawler("x/3", "x3"));

        MembershipCheck.Result r = MembershipCheck.check(units, CRAWLER);

        assertThat(r.refused()).isFalse();
        assertThat(r.droppedCopyRuns()).containsExactly(COPY_1, COPY_2);
        assertThat(r.units()).containsExactly(crawler("x/1", "x1-new"), crawler("x/3", "x3"));
    }

    @Test
    @Tag("RKG-14")
    void RKG14_withNoDraftRunEveryStaleCopyIsDropped() {
        List<CatalogUnit> units = List.of(crawler("x/1", "x1"), copy(COPY_1, "x/9", "x9"));

        MembershipCheck.Result r = MembershipCheck.check(units, null);

        assertThat(r.refused()).isFalse();
        assertThat(r.droppedCopyRuns()).containsExactly(COPY_1);
        assertThat(r.units()).containsExactly(crawler("x/1", "x1"));
    }
}
