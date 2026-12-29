package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.CatalogDiffReadRepository;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffRun;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DiffUnit;
import io.github.mjh5153.comply.review.domain.DiffOrigin;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.review.domain.UnitChange;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-22", "RKG-23"})
class CatalogDiffServiceTest {
    private static final CatalogVersionId CURRENT = CatalogVersionId.of("catalog_2026_12_01_1");

    private final ReviewFakes.Store store = new ReviewFakes.Store();
    private final FakeDiffs diffs = new FakeDiffs();
    private final CatalogDiffService service = new CatalogDiffService(store, diffs, store, ReviewFakes.CLOCK);

    private static ContentHash h(String s) {
        return ContentHash.of(s.getBytes(StandardCharsets.UTF_8));
    }

    private static DiffUnit unit(String locator, UUID run, String body) {
        return new DiffUnit(locator, run, false, h(body), null, 0, "section", null, null);
    }

    /** A published current catalog holding {@code run}, with unit rows read from {@code body}. */
    private void current(MemberRun run, String locator, String body) {
        store.runs.put(run.runId(), run);
        store.pointer = CURRENT;
        store.members.put(CURRENT, List.of(run));
        diffs.current = CURRENT;
        diffs.units.put(run.runId(), List.of(unit(locator, run.runId(), body)));
    }

    private UUID draft(MemberRun run, String locator, String body) {
        UUID id = store.add(DraftState.DRAFT_PARSED, run, true);
        diffs.units.put(run.runId(), List.of(unit(locator, run.runId(), body)));
        return id;
    }

    @Test
    @Tag("RKG-23")
    void RKG23_backfillWritesAMissingDiffPerVersionOldestFirstAndAuditsOnce() {
        CatalogVersionId first = CatalogVersionId.of("catalog_2026_01_01_1");
        CatalogVersionId second = CatalogVersionId.of("catalog_2026_01_02_1");
        store.toBackfill.add(new VersionToBackfill(first, null, true));
        store.toBackfill.add(new VersionToBackfill(second, first, true));

        int written = service.backfill(ReviewFakes.publisher("pub"));

        assertThat(written).isEqualTo(2);
        assertThat(store.diffs).extracting(h -> h.to()).containsExactly(first, second);
        assertThat(store.diffs).extracting(h -> h.from()).containsExactly(null, first);
        assertThat(store.diffs).allSatisfy(h -> assertThat(h.origin()).isEqualTo(DiffOrigin.BACKFILL));
        assertThat(store.audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("catalog.diff_backfill");
            assertThat(a.targetType()).isEqualTo("catalog_diff");
            assertThat(a.targetRef()).isEqualTo(second.value());
            assertThat(a.targetVersion()).isEqualTo("2");
        });
    }

    @Test
    @Tag("RKG-23")
    void RKG23_aBackfillWithNothingMissingWritesNoneAndStillAuditsOnce() {
        assertThat(service.backfill(ReviewFakes.publisher("pub"))).isZero();
        assertThat(store.diffs).isEmpty();
        assertThat(store.audits).singleElement().satisfies(a -> {
            assertThat(a.targetRef()).isEqualTo("none");
            assertThat(a.targetVersion()).isEqualTo("0");
        });
    }

    @Test
    @Tag("RKG-23")
    void RKG23_backfillNeedsThePublisherRole() {
        store.toBackfill.add(new VersionToBackfill(CatalogVersionId.of("catalog_2026_01_01_1"), null, true));
        assertThatThrownBy(() -> service.backfill(ReviewFakes.reviewer("rev")))
                .isInstanceOfSatisfying(ReviewException.class,
                        e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.MISSING_ROLE));
        assertThat(store.diffs).isEmpty();
        assertThat(store.audits).isEmpty();
    }

    @Test
    @Tag("RKG-22")
    void RKG22_thePreviewDiffsTheDraftsNextCatalogAgainstTheCurrentOne() {
        MemberRun a = ReviewFakes.run("nist-sp-800-53-r5", "req-a", 'a');
        MemberRun b = ReviewFakes.run("nist-sp-800-53-r5", "req-b", 'b');
        current(a, "a", "body-a");
        UUID draft = draft(b, "b", "body-b");

        DiffPreview preview = service.preview(ReviewFakes.reviewer("rev"), draft);

        assertThat(preview.against()).isEqualTo(CURRENT);
        assertThat(preview.rulesIncluded()).isTrue();
        assertThat(preview.findings()).isEmpty();
        assertThat(preview.result().units()).anySatisfy(u -> {
            assertThat(u.locator()).isEqualTo("b");
            assertThat(u.change()).isEqualTo(UnitChange.ADDED);
        });
        assertThat(preview.result().units()).noneMatch(u -> u.change() == UnitChange.REMOVED);
    }

    @Test
    @Tag("RKG-22")
    void RKG22_aPreviewWithPlanFindingsOmitsTheRuleDiffButKeepsTheUnits() {
        MemberRun a = ReviewFakes.run("nist-sp-800-53-r5", "req-a", 'a');
        MemberRun b = ReviewFakes.run("nist-sp-800-53-r5", "req-a", 'b');
        current(a, "a/1", "old");
        UUID draft = draft(b, "a/1", "new");
        store.carry = new CarryForwardInputs(b.runId(),
                List.of(new CatalogUnit("a/1", a.runId(), h("old"))),
                List.of(new CatalogUnit("a/1", b.runId(), h("new"))),
                List.of(new BaseRule(UUID.randomUUID(), a.runId(), UUID.randomUUID(), "a/1", "{}", h("p"),
                        List.of("a/1"))),
                List.of(), List.of());

        DiffPreview preview = service.preview(ReviewFakes.publisher("pub"), draft);

        assertThat(preview.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
        assertThat(preview.rulesIncluded()).isFalse();
        assertThat(preview.result().rules()).isEmpty();
        assertThat(preview.result().units()).singleElement()
                .satisfies(u -> assertThat(u.change()).isEqualTo(UnitChange.TEXT_CHANGED));
    }

    @Test
    @Tag("RKG-22")
    void RKG22_aPublishedDraftIsAnIllegalTransitionAndAnUnknownDraftIsNotFound() {
        MemberRun b = ReviewFakes.run("nist-sp-800-53-r5", "req-b", 'b');
        UUID draft = draft(b, "b", "body-b");
        store.setState(draft, DraftState.PUBLISHED);

        diffs.published = CURRENT;
        assertThatThrownBy(() -> service.preview(ReviewFakes.reviewer("rev"), draft))
                .isInstanceOfSatisfying(ReviewException.class, e -> {
                    assertThat(e.code()).isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION);
                    assertThat(e.catalogVersionId()).isEqualTo(CURRENT);
                });
        store.setState(draft, DraftState.WITHDRAWN);
        assertThatThrownBy(() -> service.preview(ReviewFakes.reviewer("rev"), draft))
                .isInstanceOfSatisfying(ReviewException.class, e -> {
                    assertThat(e.code()).isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION);
                    assertThat(e.catalogVersionId()).isNull();
                });
        assertThatThrownBy(() -> service.preview(ReviewFakes.reviewer("rev"), UUID.randomUUID()))
                .isInstanceOfSatisfying(ReviewException.class,
                        e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RKG-22")
    void RKG22_aPublicationLandingMidPreviewIsAConcurrentUpdate() {
        MemberRun a = ReviewFakes.run("nist-sp-800-53-r5", "req-a", 'a');
        MemberRun b = ReviewFakes.run("nist-sp-800-53-r5", "req-b", 'b');
        current(a, "a", "body-a");
        UUID draft = draft(b, "b", "body-b");
        diffs.pointerAfterFirstRead = CatalogVersionId.of("catalog_2026_12_02_1");

        assertThatThrownBy(() -> service.preview(ReviewFakes.reviewer("rev"), draft))
                .isInstanceOfSatisfying(ReviewException.class,
                        e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.CONCURRENT_UPDATE));
    }

    @Test
    @Tag("RKG-22")
    void RKG22_aMissingStoredDiffIsDiffNotFound() {
        assertThatThrownBy(() -> service.stored(ReviewFakes.reviewer("rev"), CURRENT))
                .isInstanceOfSatisfying(ReviewException.class,
                        e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DIFF_NOT_FOUND));
    }

    @Test
    @Tag("RKG-22")
    void RKG22_readsNeedAReviewerOrPublisherRole() {
        ReviewActor nobody = new ReviewActor("nobody", Set.of());
        UUID draft = draft(ReviewFakes.run("nist-sp-800-53-r5", "req-b", 'b'), "b", "body-b");

        assertThatThrownBy(() -> service.preview(nobody, draft)).isInstanceOfSatisfying(ReviewException.class,
                e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.MISSING_ROLE));
        assertThatThrownBy(() -> service.stored(nobody, CURRENT)).isInstanceOfSatisfying(ReviewException.class,
                e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.MISSING_ROLE));
    }

    private static final class FakeDiffs implements CatalogDiffReadRepository {
        CatalogVersionId current;
        CatalogVersionId published;
        /** When set, the pointer reads this after its first read: a publication landing mid-preview. */
        CatalogVersionId pointerAfterFirstRead;
        private boolean read;
        final Map<UUID, List<DiffUnit>> units = new HashMap<>();

        @Override
        public Optional<CatalogVersionId> currentCatalog() {
            CatalogVersionId now = current;
            if (pointerAfterFirstRead != null && read) {
                now = pointerAfterFirstRead;
            }
            read = true;
            return Optional.ofNullable(now);
        }

        @Override
        public DiffSide side(List<UUID> runIds) {
            List<DiffUnit> all = new ArrayList<>();
            List<DiffRun> runs = new ArrayList<>();
            for (UUID id : runIds) {
                all.addAll(units.getOrDefault(id, List.of()));
                runs.add(new DiffRun(id, "nist-sp-800-53-r5", "req-" + id, null, null));
            }
            return new DiffSide(all, runs);
        }

        @Override
        public List<DiffRule> rules(RulesetVersionId ruleset) {
            return List.of();
        }

        @Override
        public Optional<StoredDiff> stored(CatalogVersionId id) {
            return Optional.empty();
        }

        @Override
        public Optional<CatalogVersionId> publishedVersionOf(UUID draftId) {
            return Optional.ofNullable(published);
        }
    }
}
