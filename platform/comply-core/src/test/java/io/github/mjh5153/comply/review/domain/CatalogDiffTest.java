package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-16", "RKG-17", "RKG-18", "RKG-19", "RKG-20"})
class CatalogDiffTest {
    static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");
    static final UUID RUN_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID RUN_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    static final UUID COPY = UUID.fromString("00000000-0000-0000-0000-0000000000c0");

    static ContentHash h(String s) { return ContentHash.of(s.getBytes(StandardCharsets.UTF_8)); }

    /** body = the text; normalized text = lower-cased text; formatHash = hash of kind + normalized text. */
    static DiffUnit u(UUID run, String locator, String parent, int ordinal, String text) {
        String n = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return new DiffUnit(locator, run, run.equals(COPY), h(text), parent, ordinal, "REQUIREMENT", n,
                h("REQUIREMENT\n" + n));
    }

    static DiffSide side(UUID run, Instant effective, DiffUnit... units) {
        return new DiffSide(List.of(units), List.of(new DiffRun(run, "ecfr", "part-164", null, effective)));
    }

    static DiffResult diff(DiffSide before, DiffSide after) {
        return CatalogDiff.compute(new DiffInputs(before, after, List.of(), List.of(), false, AT));
    }

    static DiffUnitRow row(DiffResult r, String locator) {
        return r.units().stream().filter(x -> x.locator().equals(locator)).findFirst().orElseThrow();
    }

    @Test @Tag("RKG-17")
    void RKG17_identicalSidesProduceNoRowsNoCandidatesAndZeroCounts() {
        DiffSide s = side(RUN_A, AT, u(RUN_A, "p", null, 1, "Part"), u(RUN_A, "a", "p", 1, "Alpha text."));
        DiffResult r = diff(s, side(RUN_B, AT, u(RUN_B, "p", null, 1, "Part"), u(RUN_B, "a", "p", 1, "Alpha text.")));
        assertThat(r.units()).isEmpty();
        assertThat(r.candidates()).isEmpty();
        assertThat(r.counts()).isEqualTo(new DiffCounts(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0));
    }

    @Test @Tag("RKG-17")
    void RKG17_addedRemovedTextChangedAndFormatOnlyAreClassified() {
        DiffResult r = diff(
                side(RUN_A, AT, u(RUN_A, "a", "p", 1, "Keep logs."), u(RUN_A, "b", "p", 2, "Encrypt data."),
                        u(RUN_A, "c", "p", 3, "Old rule.")),
                side(RUN_B, AT, u(RUN_B, "a", "p", 1, "keep   LOGS"), u(RUN_B, "b", "p", 2, "Encrypt all data."),
                        u(RUN_B, "d", "p", 3, "New rule.")));
        assertThat(row(r, "a").change()).isEqualTo(UnitChange.FORMAT_ONLY);
        assertThat(row(r, "b").change()).isEqualTo(UnitChange.TEXT_CHANGED);
        assertThat(row(r, "c").change()).isEqualTo(UnitChange.REMOVED);
        assertThat(row(r, "c").afterRunId()).isNull();
        assertThat(row(r, "d").change()).isEqualTo(UnitChange.ADDED);
        assertThat(row(r, "d").beforeRunId()).isNull();
        assertThat(r.counts().unitFormatOnly()).isEqualTo(1);
        assertThat(r.counts().unitTextChanged()).isEqualTo(1);
    }

    @Test @Tag("RKG-17")
    void RKG17_anUnknownBodyShapeIsNeverFormatOnly() {
        DiffUnit before = new DiffUnit("a", RUN_A, false, h("x"), "p", 1, "REQUIREMENT", null, null);
        DiffUnit after = new DiffUnit("a", RUN_B, false, h("X"), "p", 1, "REQUIREMENT", null, null);
        DiffResult r = diff(new DiffSide(List.of(before), List.of()), new DiffSide(List.of(after), List.of()));
        assertThat(row(r, "a").change()).isEqualTo(UnitChange.TEXT_CHANGED);
    }

    @Test @Tag("RKG-17")
    void RKG17_aKindChangeIsTextChangedEvenWithTheSameText() {
        DiffUnit before = u(RUN_A, "a", "p", 1, "Same.");
        DiffUnit after = new DiffUnit("a", RUN_B, false, before.bodyHash(), "p", 1, "EXCEPTION",
                before.normalizedText(), before.formatHash());
        assertThat(row(diff(side(RUN_A, AT, before), side(RUN_B, AT, after)), "a").change())
                .isEqualTo(UnitChange.TEXT_CHANGED);
    }

    @Test @Tag("RKG-17")
    void RKG17_aMoveAndASwapAreUnchangedTextRowsButAnInsertionShiftsNothing() {
        DiffResult moved = diff(side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B.")),
                side(RUN_B, AT, u(RUN_B, "a", "q", 1, "A."), u(RUN_B, "b", "p", 2, "B.")));
        assertThat(row(moved, "a").change()).isEqualTo(UnitChange.UNCHANGED_TEXT);
        assertThat(row(moved, "a").moved()).isTrue();
        assertThat(moved.counts().unitMoved()).isEqualTo(1);

        DiffResult swapped = diff(side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B.")),
                side(RUN_B, AT, u(RUN_B, "a", "p", 2, "A."), u(RUN_B, "b", "p", 1, "B.")));
        assertThat(swapped.units()).extracting(DiffUnitRow::locator, DiffUnitRow::reordered)
                .containsExactly(tuple("a", true), tuple("b", true));

        DiffResult inserted = diff(side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B.")),
                side(RUN_B, AT, u(RUN_B, "z", "p", 1, "Z."), u(RUN_B, "a", "p", 2, "A."), u(RUN_B, "b", "p", 3, "B.")));
        assertThat(inserted.units()).extracting(DiffUnitRow::locator).containsExactly("z");
    }

    @Test @Tag("RKG-17")
    void RKG17_theFirstPublicationAddsEverything() {
        DiffResult r = diff(DiffSide.EMPTY, side(RUN_B, AT, u(RUN_B, "a", "p", 1, "A."), u(RUN_B, "b", "p", 2, "B.")));
        assertThat(r.units()).extracting(DiffUnitRow::change).containsOnly(UnitChange.ADDED);
        assertThat(r.counts().unitAdded()).isEqualTo(2);
    }

    @Test @Tag("RKG-17")
    void RKG17_anIdenticalCopyAndADroppedStaleCopyProduceNoRows() {
        DiffSide before = side(RUN_A, AT, u(RUN_A, "a", "p", 1, "A."));
        DiffSide identical = new DiffSide(List.of(u(RUN_B, "a", "p", 1, "A."), u(COPY, "a", null, 1, "A.")),
                List.of(new DiffRun(RUN_B, "ecfr", "part-164", null, AT), new DiffRun(COPY, "ecfr", "demo", null, AT)));
        assertThat(diff(before, identical).units()).isEmpty();
        DiffSide stale = new DiffSide(List.of(u(RUN_B, "a", "p", 1, "A."), u(COPY, "a", null, 1, "Old A.")),
                List.of(new DiffRun(RUN_B, "ecfr", "part-164", null, AT), new DiffRun(COPY, "ecfr", "demo", null, AT)));
        assertThat(diff(before, stale).units()).isEmpty();
    }

    @Test @Tag("RKG-18")
    void RKG18_aRenumberIsACandidateAndTheUnitsStayRemovedAndAdded() {
        DiffResult r = diff(side(RUN_A, AT, u(RUN_A, "s1", "p", 1, "Protect keys.")),
                side(RUN_B, AT, u(RUN_B, "s2", "p", 1, "Protect keys.")));
        assertThat(r.units()).extracting(DiffUnitRow::change).containsExactly(UnitChange.REMOVED, UnitChange.ADDED);
        assertThat(r.candidates()).containsExactly(new DiffCandidate(CandidateKind.RENUMBER, List.of("s1"),
                List.of("s2"), CatalogDiff.textHash("protect keys")));
    }

    @Test @Tag("RKG-18")
    void RKG18_anOrderedSplitAndAMergeAreCandidates() {
        DiffResult split = diff(side(RUN_A, AT, u(RUN_A, "s", "p", 1, "Log access. Review logs.")),
                side(RUN_B, AT, u(RUN_B, "s-1", "p", 1, "Log access."), u(RUN_B, "s-2", "p", 2, "Review logs.")));
        assertThat(split.candidates()).extracting(DiffCandidate::kind, DiffCandidate::removedLocators,
                DiffCandidate::addedLocators).containsExactly(tuple(CandidateKind.SPLIT, List.of("s"),
                List.of("s-1", "s-2")));
        DiffResult merge = diff(side(RUN_A, AT, u(RUN_A, "s-1", "p", 1, "Log access."), u(RUN_A, "s-2", "p", 2, "Review logs.")),
                side(RUN_B, AT, u(RUN_B, "s", "p", 1, "Log access. Review logs.")));
        assertThat(merge.candidates()).extracting(DiffCandidate::kind).containsExactly(CandidateKind.MERGE);
        DiffResult wrongOrder = diff(side(RUN_A, AT, u(RUN_A, "s", "p", 1, "Review logs. Log access.")),
                side(RUN_B, AT, u(RUN_B, "s-1", "p", 1, "Log access."), u(RUN_B, "s-2", "p", 2, "Review logs.")));
        assertThat(wrongOrder.candidates()).isEmpty();
    }

    @Test @Tag("RKG-18")
    void RKG18_anAmbiguousTextIsOneCandidateListingEveryUnitAndNothingIsPaired() {
        DiffResult r = diff(side(RUN_A, AT, u(RUN_A, "x1", "p", 1, "Reserved."), u(RUN_A, "x2", "p", 2, "Reserved.")),
                side(RUN_B, AT, u(RUN_B, "y1", "p", 1, "Reserved.")));
        assertThat(r.candidates()).containsExactly(new DiffCandidate(CandidateKind.RENUMBER, List.of("x1", "x2"),
                List.of("y1"), CatalogDiff.textHash("reserved")));
    }

    @Test @Tag("RKG-18")
    void RKG18_unitsWithEmptyOrUnknownTextAreNeverCandidates() {
        DiffUnit empty1 = u(RUN_A, "e1", "p", 1, "...");
        DiffUnit empty2 = u(RUN_B, "e2", "p", 1, "!!!");
        assertThat(diff(side(RUN_A, AT, empty1), side(RUN_B, AT, empty2)).candidates()).isEmpty();
    }

    @Test @Tag("RKG-19")
    void RKG19_effectiveDatesFlagFutureAndUnknownAndKeepBackDatedAsStated() {
        DiffResult future = diff(DiffSide.EMPTY, side(RUN_B, AT.plusSeconds(86400), u(RUN_B, "a", "p", 1, "A.")));
        assertThat(row(future, "a").effectiveFlag()).isEqualTo(EffectiveFlag.FUTURE_EFFECTIVE);
        DiffResult unknown = diff(DiffSide.EMPTY, side(RUN_B, null, u(RUN_B, "a", "p", 1, "A.")));
        assertThat(row(unknown, "a").effectiveFlag()).isEqualTo(EffectiveFlag.EFFECTIVE_UNKNOWN);
        DiffSide backDated = new DiffSide(List.of(u(RUN_B, "a", "p", 1, "A.")), List.of(new DiffRun(RUN_B, "ecfr",
                "part-164", AT, AT.minusSeconds(86400))));
        DiffResult past = diff(DiffSide.EMPTY, backDated);
        assertThat(row(past, "a").effectiveFlag()).isNull();
        assertThat(past.runs()).containsExactly(new DiffRunRow("AFTER", RUN_B, "ecfr", "part-164", AT,
                AT.minusSeconds(86400)));
    }

    @Test @Tag("RKG-20")
    void RKG20_ruleChangesFollowOriginAndPredicate() {
        ContentHash p1 = h("p1");
        ContentHash p2 = h("p2");
        UUID r1 = UUID.randomUUID();
        List<DiffRule> before = List.of(new DiffRule("a", r1, p1, RuleOrigin.ACCEPTED),
                new DiffRule("b", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("c", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("d", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("e", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED));
        List<DiffRule> after = List.of(new DiffRule("a", null, p1, RuleOrigin.CARRIED_IDENTICAL),
                new DiffRule("b", null, p1, RuleOrigin.CARRIED_BY_DECISION),
                new DiffRule("c", null, p2, RuleOrigin.ACCEPTED),
                new DiffRule("d", null, p1, RuleOrigin.ACCEPTED),
                new DiffRule("f", null, p2, RuleOrigin.ACCEPTED));
        DiffResult r = CatalogDiff.compute(new DiffInputs(DiffSide.EMPTY, DiffSide.EMPTY, before, after, false, AT));
        assertThat(r.rules()).extracting(DiffRuleRow::unitLocator, DiffRuleRow::change).containsExactly(
                tuple("a", RuleChange.CARRIED_IDENTICAL), tuple("b", RuleChange.CARRIED_BY_DECISION),
                tuple("c", RuleChange.PREDICATE_CHANGED), tuple("d", RuleChange.REACCEPTED),
                tuple("e", RuleChange.RETIRED), tuple("f", RuleChange.NEW));
        assertThat(r.rules().get(0).beforeRuleId()).isEqualTo(r1);
        assertThat(r.counts()).isEqualTo(new DiffCounts(0, 0, 0, 0, 0, 1, 2, 1, 1, 1, 0, 0));
    }

    @Test @Tag("RKG-20")
    void RKG20_legacyRulesIgnoreOriginAndAMissingRuleIsNotCarried() {
        ContentHash p1 = h("p1");
        List<DiffRule> before = List.of(new DiffRule("a", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED),
                new DiffRule("b", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED));
        List<DiffRule> after = List.of(new DiffRule("a", UUID.randomUUID(), p1, RuleOrigin.ACCEPTED));
        DiffResult r = CatalogDiff.compute(new DiffInputs(DiffSide.EMPTY, DiffSide.EMPTY, before, after, true, AT));
        assertThat(r.rules()).extracting(DiffRuleRow::change)
                .containsExactly(RuleChange.CARRIED_IDENTICAL, RuleChange.NOT_CARRIED);
    }

    @Test @Tag("RKG-16")
    void RKG16_theResultAndContentHashDoNotDependOnInputOrder() {
        List<DiffUnit> b = List.of(u(RUN_A, "a", "p", 1, "A."), u(RUN_A, "b", "p", 2, "B."), u(RUN_A, "c", "p", 3, "C."));
        List<DiffUnit> a = List.of(u(RUN_B, "a", "p", 1, "A!"), u(RUN_B, "d", "p", 2, "C."), u(RUN_B, "b", "q", 3, "B."));
        DiffResult one = diff(new DiffSide(b, List.of()), new DiffSide(a, List.of()));
        List<DiffUnit> b2 = new ArrayList<>(b);
        List<DiffUnit> a2 = new ArrayList<>(a);
        Collections.reverse(b2);
        Collections.reverse(a2);
        DiffResult two = diff(new DiffSide(b2, List.of()), new DiffSide(a2, List.of()));
        assertThat(two).isEqualTo(one);
        assertThat(one.contentHash()).isNotNull();
    }
}
