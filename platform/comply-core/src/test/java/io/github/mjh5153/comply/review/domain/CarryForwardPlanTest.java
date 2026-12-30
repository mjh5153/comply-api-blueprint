package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-01", "RKG-02", "RKG-03", "RKG-04", "RKG-05", "RKG-12", "RKG-13", "RKG-14", "RKG-24"})
class CarryForwardPlanTest {
    static final UUID OLD_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    static final UUID NEW_A = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    static final UUID RUN_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    static final UUID DRAFT = UUID.fromString("00000000-0000-0000-0000-0000000000d0");
    static final UUID COPY = UUID.fromString("00000000-0000-0000-0000-0000000000c0");

    static ContentHash h(String s) {
        return ContentHash.of(s.getBytes(StandardCharsets.UTF_8));
    }

    static CatalogUnit unit(String locator, UUID run, String body) {
        return new CatalogUnit(locator, run, h(body));
    }

    static CatalogUnit copyUnit(String locator, UUID run, String body) {
        return new CatalogUnit(locator, run, h(body), true);
    }

    static BaseRule rule(String locator, UUID run, String... supporting) {
        return new BaseRule(UUID.nameUUIDFromBytes(("rule" + locator + run).getBytes(StandardCharsets.UTF_8)), run,
                UUID.nameUUIDFromBytes(("prop" + locator).getBytes(StandardCharsets.UTF_8)), locator,
                "{\"root\":\"" + locator + "\"}", h("pred" + locator), List.of(supporting));
    }

    static AcceptedRule accepted(String locator, String... supporting) {
        return new AcceptedRule(UUID.nameUUIDFromBytes(("new" + locator).getBytes(StandardCharsets.UTF_8)), locator,
                "{\"new\":\"" + locator + "\"}", h("newpred" + locator), List.of(supporting));
    }

    static CarryDecision decision(CarryUnit u, CarryChoice choice, Instant at) {
        return new CarryDecision(UUID.randomUUID(), DRAFT, u.unitLocator(), u.baseRule().ruleId(),
                u.baseRule().proposalId(), u.baseHash(), choice, CarryReason.OTHER, "reviewer", new RecordedInstant(at));
    }

    static Map<String, RuleOrigin> origins(CarryForwardPlan plan) {
        return plan.rules().stream().collect(Collectors.toMap(PlannedRule::unitLocator, PlannedRule::origin));
    }

    /** Old catalog: run A (a/1, a/2) and run B (b/1). New catalog replaces A with NEW_A. */
    static CarryForwardInputs inputs(List<CatalogUnit> newA, List<BaseRule> base, List<AcceptedRule> acc,
                                     List<CarryDecision> decisions) {
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1"), unit("a/2", OLD_A, "a2"), unit("b/1", RUN_B, "b1"));
        List<CatalogUnit> fresh = new ArrayList<>(newA);
        fresh.add(unit("b/1", RUN_B, "b1"));
        return new CarryForwardInputs(NEW_A, old, fresh, base, acc, decisions);
    }

    @Test
    @Tag("RKG-01")
    void RKG01_rulesOfUntouchedRunsAndIdenticalUnitsAreCarried() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(
                List.of(unit("a/1", NEW_A, "a1"), unit("a/2", NEW_A, "a2")),
                List.of(rule("a/1", OLD_A, "a/1"), rule("b/1", RUN_B, "b/1")), List.of(), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(origins(plan)).containsOnly(Map.entry("a/1", RuleOrigin.CARRIED_IDENTICAL),
                Map.entry("b/1", RuleOrigin.CARRIED_IDENTICAL));
        assertThat(plan.rules()).filteredOn(r -> r.unitLocator().equals("a/1")).singleElement()
                .satisfies(r -> {
                    assertThat(r.runId()).isEqualTo(NEW_A);
                    assertThat(r.carriedFrom()).isEqualTo(rule("a/1", OLD_A).ruleId());
                });
        assertThat(plan.rules()).filteredOn(r -> r.unitLocator().equals("b/1")).singleElement()
                .extracting(PlannedRule::runId).isEqualTo(RUN_B);
        assertThat(plan.counts()).isEqualTo(new CarryCounts(0, 2, 0, 0, 0));
    }

    @Test
    @Tag("RKG-02")
    void RKG02_anAcceptedRuleReplacesTheBaseRuleForItsUnit() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(accepted("a/1", "a/1")), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.ACCEPTED);
            assertThat(r.carriedFrom()).isNull();
            assertThat(r.runId()).isEqualTo(NEW_A);
        });
        assertThat(plan.decisionUnits()).isEmpty();
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aChangedUnitWithoutARuleNeedsADecision() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
        assertThat(plan.rules()).isEmpty();
        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.changeKind()).isEqualTo(ChangeKind.UNIT_CHANGED);
            assertThat(u.changedLocators()).containsExactly("a/1");
            assertThat(u.newUnitRunId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-03")
    void RKG03_keepCarriesByDecisionAndRetireOmits() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1-changed"), unit("a/2", NEW_A, "a2-changed")),
                List.of(rule("a/1", OLD_A, "a/1"), rule("a/2", OLD_A, "a/2")), List.of(), List.of());
        List<CarryUnit> pending = CarryForwardPlan.of(base).pending();
        Instant t = Instant.parse("2026-12-24T10:00:00Z");
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(base.newRunId(), base.oldCatalog(),
                base.newCatalog(), base.baseRules(), List.of(),
                List.of(decision(pending.get(0), CarryChoice.KEEP, t), decision(pending.get(1), CarryChoice.RETIRE, t))));

        assertThat(plan.findings()).isEmpty();
        assertThat(origins(plan)).containsOnly(Map.entry("a/1", RuleOrigin.CARRIED_BY_DECISION));
        assertThat(plan.counts()).isEqualTo(new CarryCounts(0, 0, 1, 1, 0));
        assertThat(plan.decided()).hasSize(2);
    }

    @Test
    @Tag("RKG-03")
    void RKG03_theNewestDecisionWinsAndAStaleHashIsIgnored() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of());
        CarryUnit u = CarryForwardPlan.of(base).pending().get(0);
        CarryDecision older = decision(u, CarryChoice.RETIRE, Instant.parse("2026-12-24T10:00:00Z"));
        CarryDecision newer = decision(u, CarryChoice.KEEP, Instant.parse("2026-12-24T11:00:00Z"));
        CarryDecision stale = new CarryDecision(UUID.randomUUID(), DRAFT, "a/1", u.baseRule().ruleId(),
                u.baseRule().proposalId(), h("other"),
                CarryChoice.KEEP, CarryReason.OTHER, "reviewer", new RecordedInstant(Instant.parse("2026-12-24T12:00:00Z")));

        assertThat(origins(CarryForwardPlan.of(withDecisions(base, older, newer))))
                .containsOnly(Map.entry("a/1", RuleOrigin.CARRIED_BY_DECISION));
        assertThat(CarryForwardPlan.of(withDecisions(base, older, newer, stale)).findings())
                .containsExactly(FindingCode.CARRY_DECISION_MISSING);
    }

    /** The base rule as another source's publication carried it: same proposal and content, a new rule_id. */
    static BaseRule recarried(BaseRule r) {
        return new BaseRule(UUID.nameUUIDFromBytes(("recarried" + r.ruleId()).getBytes(StandardCharsets.UTF_8)),
                r.runId(), r.proposalId(), r.unitLocator(), r.predicateJson(), r.predicateHash(), r.supportingLocators());
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aDecisionStillAppliesWhenTheBaseRuleWasCarriedIntoANewerRulesetUnderANewRuleId() {
        CarryForwardInputs before = inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of());
        CarryUnit u = CarryForwardPlan.of(before).pending().get(0);
        CarryDecision keep = decision(u, CarryChoice.KEEP, Instant.parse("2026-12-24T10:00:00Z"));
        CarryForwardInputs after = new CarryForwardInputs(before.newRunId(), before.oldCatalog(), before.newCatalog(),
                List.of(recarried(rule("a/1", OLD_A, "a/1"))), List.of(), List.of(keep));

        CarryForwardPlan plan = CarryForwardPlan.of(after);

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.CARRIED_BY_DECISION);
            assertThat(r.carriedFrom()).isEqualTo(recarried(rule("a/1", OLD_A)).ruleId());
        });
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aDecisionForAnotherProposalOnTheSameUnitIsIgnored() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1-changed")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of());
        CarryUnit u = CarryForwardPlan.of(base).pending().get(0);
        CarryDecision otherProposal = new CarryDecision(UUID.randomUUID(), DRAFT, "a/1", u.baseRule().ruleId(),
                UUID.randomUUID(), u.baseHash(), CarryChoice.KEEP, CarryReason.OTHER, "reviewer",
                new RecordedInstant(Instant.parse("2026-12-24T10:00:00Z")));

        assertThat(CarryForwardPlan.of(withDecisions(base, otherProposal)).findings())
                .containsExactly(FindingCode.CARRY_DECISION_MISSING);
    }

    static CarryForwardInputs withDecisions(CarryForwardInputs in, CarryDecision... ds) {
        return new CarryForwardInputs(in.newRunId(), in.oldCatalog(), in.newCatalog(), in.baseRules(), in.accepted(),
                List.of(ds));
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aChangedSupportingUnitNeedsADecisionEvenAcrossRuns() {
        // a/1 is unchanged but cites b/1; the publication replaces run B's b/1 (new catalog with changed b/1).
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1"), unit("b/1", RUN_B, "b1"));
        UUID newB = UUID.randomUUID();
        List<CatalogUnit> fresh = List.of(unit("a/1", OLD_A, "a1"), unit("b/1", newB, "b1-changed"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(newB, old, fresh,
                List.of(rule("a/1", OLD_A, "a/1", "b/1")), List.of(), List.of()));

        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.changeKind()).isEqualTo(ChangeKind.SUPPORT_CHANGED);
            assertThat(u.changedLocators()).containsExactly("b/1");
        });
    }

    @Test
    @Tag("RKG-04")
    void RKG04_aRuleWhoseUnitIsGoneIsRemovedWithoutADecision() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/2", NEW_A, "a2")),
                List.of(rule("a/1", OLD_A, "a/1")), List.of(), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).isEmpty();
        assertThat(plan.counts().removedWithUnit()).isEqualTo(1);
    }

    @Test
    @Tag("RKG-04")
    void RKG04_aKeptRuleWhoseSupportingUnitVanishedFailsLocatorMissing() {
        CarryForwardInputs base = inputs(List.of(unit("a/1", NEW_A, "a1")),
                List.of(rule("a/1", OLD_A, "a/1", "a/2")), List.of(), List.of());
        CarryUnit u = CarryForwardPlan.of(base).pending().get(0);
        CarryForwardPlan plan = CarryForwardPlan.of(withDecisions(base,
                decision(u, CarryChoice.KEEP, Instant.parse("2026-12-24T10:00:00Z"))));

        assertThat(u.changeKind()).isEqualTo(ChangeKind.SUPPORT_CHANGED);
        assertThat(plan.findings()).containsExactly(FindingCode.LOCATOR_MISSING);
    }

    @Test
    @Tag("RKG-05")
    void RKG05_twoAcceptedRulesForOneLocatorAreAmbiguous() {
        CarryForwardPlan plan = CarryForwardPlan.of(inputs(List.of(unit("a/1", NEW_A, "a1")), List.of(),
                List.of(accepted("a/1", "a/1"), new AcceptedRule(UUID.randomUUID(), "a/1", "{}", h("x"),
                        List.of("a/1"))), List.of()));

        assertThat(plan.findings()).contains(FindingCode.RULE_UNIT_AMBIGUOUS);
    }

    @Test
    @Tag("RKG-05")
    void RKG05_aLocatorWithDifferentTextInTwoRunsIsADuplicateCitation() {
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1"), unit("a/1", RUN_B, "a1-other"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, List.of(), fresh, List.of(),
                List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.DUPLICATE_CITATION);
    }

    @Test
    @Tag("RKG-12")
    void RKG12_anIdenticalCopyIsNoDuplicateAndRulesBindToTheCrawlerUnit() {
        // The copy is listed first, as a run-id order could list it; the crawler unit still wins.
        List<CatalogUnit> old = List.of(copyUnit("a/1", COPY, "a1"), unit("a/1", OLD_A, "a1"));
        List<CatalogUnit> fresh = List.of(copyUnit("a/1", COPY, "a1"), unit("a/1", NEW_A, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh,
                List.of(rule("a/1", COPY, "a/1")), List.of(), List.of()));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.droppedCopyRuns()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.CARRIED_IDENTICAL);
            assertThat(r.runId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-13")
    void RKG13_publishingAStaleCopyDraftIsAStaleCopyFinding() {
        List<CatalogUnit> fresh = List.of(unit("a/1", OLD_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(COPY, List.of(unit("a/1", OLD_A, "a1-new")),
                fresh, List.of(), List.of(), List.of()));

        assertThat(plan.findings()).containsExactly(FindingCode.STALE_COPY);
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aStaleCopyIsDroppedAndItsRuleNeedsADecisionAgainstItsOwnText() {
        // The copy's a/1 text "a1" no longer matches the crawler's: the copy leaves both catalogs' canonical view,
        // and the copy's rule compares its own old text with the new crawler text, so a decision is required.
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh,
                List.of(rule("a/1", COPY, "a/1")), List.of(), List.of()));

        assertThat(plan.droppedCopyRuns()).containsExactly(COPY);
        assertThat(plan.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.changeKind()).isEqualTo(ChangeKind.UNIT_CHANGED);
            assertThat(u.newUnitRunId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aStaleCopyRuleWhoseSupportingTextDiffersIsNotCarriedIdentical() {
        // The copy's own unit a/1 matches the crawler, but its supporting unit a/1/s does not: the rule was accepted
        // against "s-old", so it must not be silently bound to the crawler's "s-new".
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1"), unit("a/1/s", OLD_A, "s-new"),
                copyUnit("a/1", COPY, "a1"), copyUnit("a/1/s", COPY, "s-old"));
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1"), unit("a/1/s", NEW_A, "s-new"),
                copyUnit("a/1", COPY, "a1"), copyUnit("a/1/s", COPY, "s-old"));
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh,
                List.of(rule("a/1", COPY, "a/1/s")), List.of(), List.of()));

        assertThat(plan.droppedCopyRuns()).containsExactly(COPY);
        assertThat(plan.rules()).isEmpty();
        assertThat(plan.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
        assertThat(plan.pending()).singleElement().satisfies(u -> {
            assertThat(u.changeKind()).isEqualTo(ChangeKind.SUPPORT_CHANGED);
            assertThat(u.changedLocators()).containsExactly("a/1/s");
            assertThat(u.newUnitRunId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aKeptRuleOfADroppedCopyIsCarriedOntoTheCrawlerRun() {
        List<CatalogUnit> old = List.of(unit("a/1", OLD_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        List<CatalogUnit> fresh = List.of(unit("a/1", NEW_A, "a1-new"), copyUnit("a/1", COPY, "a1"));
        BaseRule base = rule("a/1", COPY, "a/1");
        CarryForwardInputs first = new CarryForwardInputs(NEW_A, old, fresh, List.of(base), List.of(), List.of());
        CarryUnit pending = CarryForwardPlan.of(first).pending().get(0);
        CarryForwardPlan plan = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, old, fresh, List.of(base), List.of(),
                List.of(decision(pending, CarryChoice.KEEP, Instant.parse("2026-12-27T00:00:00Z")))));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).singleElement().satisfies(r -> {
            assertThat(r.origin()).isEqualTo(RuleOrigin.CARRIED_BY_DECISION);
            assertThat(r.runId()).isEqualTo(NEW_A);
        });
    }

    @Test
    @Tag("RKG-01")
    void RKG01_emptyBaseAndSelfCitationAreHandled() {
        CarryForwardPlan first = CarryForwardPlan.of(new CarryForwardInputs(NEW_A, List.of(),
                List.of(unit("a/1", NEW_A, "a1")), List.of(), List.of(accepted("a/1", "a/1")), List.of()));
        assertThat(first.findings()).isEmpty();
        assertThat(first.counts()).isEqualTo(new CarryCounts(1, 0, 0, 0, 0));
        assertThat(first.rules()).extracting(PlannedRule::unitLocator).containsExactly("a/1");
    }

    @Test
    @Tag("RKG-03")
    void RKG03_theBaseHashChangesWithAnyInput() {
        BaseRule r = rule("a/1", OLD_A, "a/1", "a/2");
        Map<String, CatalogUnit> old = Map.of("a/1", unit("a/1", OLD_A, "a1"), "a/2", unit("a/2", OLD_A, "a2"));
        Map<String, CatalogUnit> fresh = Map.of("a/1", unit("a/1", NEW_A, "a1x"), "a/2", unit("a/2", NEW_A, "a2"));
        Map<String, CatalogUnit> fresher = Map.of("a/1", unit("a/1", NEW_A, "a1x"), "a/2", unit("a/2", NEW_A, "a2y"));

        assertThat(CarryForwardPlan.baseHash(r, old, fresh)).isEqualTo(CarryForwardPlan.baseHash(r, old, fresh));
        assertThat(CarryForwardPlan.baseHash(r, old, fresh)).isNotEqualTo(CarryForwardPlan.baseHash(r, old, fresher));
    }

    private static CarryForwardInputs withRetired(CarryForwardInputs in, Set<UUID> retired) {
        return new CarryForwardInputs(in.newRunId(), in.oldCatalog(), in.newCatalog(), in.baseRules(), in.accepted(),
                in.decisions(), retired);
    }

    /** RKG-24 (owner decision 2026-12-30): a rule a reviewer retired in a published draft is dropped quietly. */
    @Test
    @Tag("RKG-24")
    void RKG24_aRetiredRuleReadByLookBackIsExcludedWithoutAFindingOrACount() {
        BaseRule retired = rule("a/1", OLD_A, "a/1");
        CarryForwardPlan plan = CarryForwardPlan.of(withRetired(inputs(
                List.of(unit("a/1", NEW_A, "a1"), unit("a/2", NEW_A, "a2")),
                List.of(retired, rule("b/1", RUN_B, "b/1")), List.of(), List.of()), Set.of(retired.proposalId())));

        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).extracting(PlannedRule::unitLocator).containsExactly("b/1");
        assertThat(plan.pending()).isEmpty();
        assertThat(plan.decisionUnits()).isEmpty();
        assertThat(plan.counts().retired()).isZero();
        assertThat(plan.counts().removedWithUnit()).isZero();
    }

    @Test
    @Tag("RKG-24")
    void RKG24_aRetiredRuleWhoseUnitChangedNeedsNoDecisionAndIsStillExcluded() {
        BaseRule retired = rule("a/1", OLD_A, "a/1");
        CarryForwardPlan plan = CarryForwardPlan.of(withRetired(inputs(
                List.of(unit("a/1", NEW_A, "a1-changed")), List.of(retired), List.of(), List.of()),
                Set.of(retired.proposalId())));

        assertThat(plan.findings()).doesNotContain(FindingCode.CARRY_DECISION_MISSING);
        assertThat(plan.findings()).isEmpty();
        assertThat(plan.rules()).isEmpty();
        assertThat(plan.pending()).isEmpty();
    }

    @Test
    @Tag("RKG-24")
    void RKG24_aRetiredRuleReplacedByAnAcceptedRuleOrWhoseUnitWasRemovedRaisesNothing() {
        BaseRule retired = rule("a/1", OLD_A, "a/1");
        Set<UUID> ids = Set.of(retired.proposalId());

        CarryForwardPlan replaced = CarryForwardPlan.of(withRetired(inputs(
                List.of(unit("a/1", NEW_A, "a1")), List.of(retired), List.of(accepted("a/1", "a/1")), List.of()), ids));
        assertThat(replaced.findings()).isEmpty();
        assertThat(replaced.rules()).singleElement().extracting(PlannedRule::origin).isEqualTo(RuleOrigin.ACCEPTED);

        CarryForwardPlan removed = CarryForwardPlan.of(withRetired(inputs(
                List.of(unit("a/2", NEW_A, "a2")), List.of(retired), List.of(), List.of()), ids));
        assertThat(removed.findings()).isEmpty();
        assertThat(removed.counts().removedWithUnit()).isEqualTo(1);
    }
}
