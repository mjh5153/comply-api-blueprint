package io.github.mjh5153.comply.rules.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DOM-03", "AC-09", "DEC-SCOPE-SEL", "INV-09", "SCAN-18", "SCAN-19", "SCAN-20", "SCAN-21"})
class ApplicabilityMapperTest {
    private static final Instant AT = Instant.parse("2026-11-28T12:00:00Z");
    private static final ScopeSelection HIPAA = new ScopeSelection(List.of("hipaa"), List.of());
    private static final ContentHash H = ContentHash.of("p".getBytes(StandardCharsets.UTF_8));

    private static PublishedRule rule(String locator, Predicate p) {
        return new PublishedRule(UUID.fromString("00000000-0000-0000-0000-000000000001"), locator, p, H,
                List.of(locator));
    }

    private static Predicate eq(String fact, Object v) { return new Predicate.FactEquals(fact, v); }

    private static ApplicabilityStatus status(Predicate p, Map<String, FactValue> facts) {
        return ApplicabilityMapper.map(rule("hipaa:164.502", p), facts, HIPAA, Set.of(), AT).status();
    }

    @Test
    @Tag("DOM-03")
    @Tag("AC-09")
    void DOM03_AC09_theEngineJoinsContextScopeAndRules() {
        Predicate p = new Predicate.All(List.of(eq("hipaa.covered_entity", true),
                new Predicate.ScopeIncludes("hipaa:164.502")));
        assertThat(status(p, Map.of("hipaa.covered_entity", FactValue.known(true))))
                .isEqualTo(ApplicabilityStatus.APPLICABLE);
        assertThat(status(p, Map.of("hipaa.covered_entity", FactValue.known(false))))
                .isEqualTo(ApplicabilityStatus.NOT_APPLICABLE);
        assertThat(status(new Predicate.All(List.of(eq("hipaa.covered_entity", true),
                new Predicate.ExceptionClause("hipaa:164.502(b)", eq("hipaa.business_associate", true)))),
                Map.of("hipaa.covered_entity", FactValue.known(true),
                        "hipaa.business_associate", FactValue.known(true))))
                .isEqualTo(ApplicabilityStatus.EXEMPT);
    }

    @Test
    @Tag("DEC-SCOPE-SEL")
    @Tag("INV-09")
    void DECSCOPESEL_INV09_anUnselectedRuleIsOutOfScope() {
        RuleOutcome o = ApplicabilityMapper.map(rule("nist-800-53r5:ac-2", eq("nist.system_in_scope", true)),
                Map.of(), HIPAA, Set.of(), AT);
        assertThat(o.status()).isEqualTo(ApplicabilityStatus.OUT_OF_SCOPE);
        assertThat(o.reviewStatus()).isEqualTo(ReviewStatus.NOT_REQUIRED);
    }

    @Test
    @Tag("INV-09")
    @Tag("SCAN-18")
    void INV09_SCAN18_missingFactsGiveRequiresMoreInformationOrPotentiallyApplicable() {
        // Each missing fact alone can decide: all(f1, f2) with both missing.
        Predicate both = new Predicate.All(List.of(eq("a.f1", true), eq("a.f2", true)));
        assertThat(status(both, Map.of())).isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        // f1 alone cannot decide any(all(f1, f2), f3).
        Predicate nested = new Predicate.Any(List.of(both, eq("a.f3", true)));
        assertThat(ApplicabilityMapper.onDecidingPath(nested, Map.of(), HIPAA, "a.f1")).isFalse();
        assertThat(status(nested, Map.of())).isEqualTo(ApplicabilityStatus.POTENTIALLY_APPLICABLE);
        // An asserted-UNKNOWN fact is missing exactly like an unasserted one.
        assertThat(status(eq("a.f1", true), Map.of("a.f1", FactValue.UNKNOWN)))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        // A missing fact never yields APPLICABLE or NOT_APPLICABLE when it is on the deciding path.
        assertThat(status(new Predicate.FactIn("a.s", List.of("X")), Map.of()))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        assertThat(status(new Predicate.FactAtLeast("a.n", BigDecimal.TEN), Map.of()))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        assertThat(status(new Predicate.FactExists("a.x"), Map.of()))
                .isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
    }

    @Test
    @Tag("INV-09")
    @Tag("SCAN-18")
    void INV09_SCAN18_aValueBetweenTwoThresholdsCanDecideTheRule() {
        Predicate n = new Predicate.All(List.of(new Predicate.FactAtLeast("a.n", new BigDecimal("7")),
                new Predicate.Not(eq("a.n", new BigDecimal("7"))),
                new Predicate.Not(new Predicate.FactAtLeast("a.n", new BigDecimal("8")))));
        Predicate rule = new Predicate.Any(List.of(n, eq("a.m", true)));
        // Only n = 7.5 (strictly between the thresholds 7 and 8) makes the first branch TRUE.
        assertThat(ApplicabilityMapper.onDecidingPath(rule, Map.of(), HIPAA, "a.n")).isTrue();
        assertThat(status(rule, Map.of())).isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        assertThat(ApplicabilityMapper.candidates(rule, "a.n")).contains(FactValue.known(new BigDecimal("7.5")),
                FactValue.known(new BigDecimal("6")), FactValue.known(new BigDecimal("9")));
    }

    @Test
    @Tag("SCAN-18")
    void SCAN18_theSixResultValuesAreTheOnlyValues() {
        assertThat(ApplicabilityStatus.values()).extracting(Enum::name).containsExactly("APPLICABLE",
                "NOT_APPLICABLE", "EXEMPT", "OUT_OF_SCOPE", "REQUIRES_MORE_INFORMATION", "POTENTIALLY_APPLICABLE");
    }

    @Test
    @Tag("SCAN-19")
    void SCAN19_matchedAndUnmatchedPredicatesAreListedByNodePath() {
        RuleOutcome o = ApplicabilityMapper.map(rule("hipaa:1", new Predicate.Any(List.of(eq("a.t", true),
                eq("a.f", true), eq("a.m", true)))), Map.of("a.t", FactValue.known(true),
                "a.f", FactValue.known(false)), HIPAA, Set.of(), AT);
        assertThat(o.matched()).containsExactly("$.of[0]");
        assertThat(o.unmatched()).containsExactly("$.of[1]");
        assertThat(o.missingFacts()).containsExactly("a.m");
        assertThat(o.factsUsed()).containsExactly("a.f", "a.m", "a.t");
        assertThat(o.locators()).containsExactly("hipaa:1");
    }

    @Test
    @Tag("SCAN-20")
    void SCAN20_everyOutcomeCarriesEvaluatedAtAndEngineVersion() {
        RuleOutcome o = ApplicabilityMapper.map(rule("hipaa:1", eq("a.t", true)), Map.of(), HIPAA, Set.of(), AT);
        assertThat(o.evaluatedAt()).isEqualTo(AT);
        assertThat(o.engineVersion()).isEqualTo("engine/1").isEqualTo(PredicateEvaluator.ENGINE_VERSION);
        assertThat(o.predicateHash()).isEqualTo(H);
    }

    @Test
    @Tag("SCAN-21")
    void SCAN21_uncertainOrProvisionalResultsNeedHumanReview() {
        Map<String, FactValue> known = Map.of("hipaa.covered_entity", FactValue.known(true));
        Predicate p = eq("hipaa.covered_entity", true);
        assertThat(ApplicabilityMapper.map(rule("hipaa:1", p), known, HIPAA, Set.of(), AT).reviewStatus())
                .isEqualTo(ReviewStatus.NOT_REQUIRED);
        assertThat(ApplicabilityMapper.map(rule("hipaa:1", p), known, HIPAA, Set.of("hipaa.covered_entity"), AT)
                .reviewStatus()).isEqualTo(ReviewStatus.HUMAN_REVIEW);
        assertThat(ApplicabilityMapper.map(rule("hipaa:1", p), Map.of(), HIPAA, Set.of(), AT).reviewStatus())
                .isEqualTo(ReviewStatus.HUMAN_REVIEW);
    }
}
