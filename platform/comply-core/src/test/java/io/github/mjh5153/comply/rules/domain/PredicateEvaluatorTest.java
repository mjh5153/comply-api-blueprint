package io.github.mjh5153.comply.rules.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-AST", "FR-11", "INV-08"})
class PredicateEvaluatorTest {
    private static final ScopeSelection HIPAA = new ScopeSelection(List.of("hipaa"), List.of());

    private static Predicate eq(String fact, Object v) { return new Predicate.FactEquals(fact, v); }

    private static Kleene run(Predicate p, Map<String, FactValue> facts) {
        return PredicateEvaluator.evaluate(p, facts, HIPAA).effective();
    }

    @Test
    @Tag("DEC-AST")
    void DECAST_everyNodeFollowsTheKleeneTable() {
        Map<String, FactValue> f = Map.of("a.t", FactValue.known(true), "a.f", FactValue.known(false),
                "a.u", FactValue.UNKNOWN);
        Predicate t = eq("a.t", true), fa = eq("a.f", true), u = eq("a.u", true), missing = eq("a.none", true);
        Kleene[][] and = {
                {run(new Predicate.All(List.of(t, t)), f), Kleene.TRUE},
                {run(new Predicate.All(List.of(t, fa)), f), Kleene.FALSE},
                {run(new Predicate.All(List.of(t, u)), f), Kleene.UNKNOWN},
                {run(new Predicate.All(List.of(fa, u)), f), Kleene.FALSE},
                {run(new Predicate.Any(List.of(fa, fa)), f), Kleene.FALSE},
                {run(new Predicate.Any(List.of(t, u)), f), Kleene.TRUE},
                {run(new Predicate.Any(List.of(fa, u)), f), Kleene.UNKNOWN},
                {run(new Predicate.Not(u), f), Kleene.UNKNOWN},
                {run(new Predicate.Not(t), f), Kleene.FALSE},
                {run(missing, f), Kleene.UNKNOWN}};
        for (Kleene[] row : and) {
            assertThat(row[0]).isEqualTo(row[1]);
        }
        assertThat(run(new Predicate.FactExists("a.t"), f)).isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.FactExists("a.x"), Map.of("a.x", FactValue.ABSENT))).isEqualTo(Kleene.FALSE);
        assertThat(run(new Predicate.FactExists("a.none"), f)).isEqualTo(Kleene.UNKNOWN);
        assertThat(run(new Predicate.FactExists("a.u"), f)).isEqualTo(Kleene.UNKNOWN);
        assertThat(run(eq("a.x", true), Map.of("a.x", FactValue.ABSENT))).isEqualTo(Kleene.FALSE);
        assertThat(run(new Predicate.FactIn("a.s", List.of("X", "Y")), Map.of("a.s", FactValue.known("Y"))))
                .isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.FactIn("a.s", List.of("X")), Map.of("a.s", FactValue.known("Y"))))
                .isEqualTo(Kleene.FALSE);
        assertThat(run(new Predicate.FactAtLeast("a.n", new BigDecimal("50")),
                Map.of("a.n", FactValue.known(new BigDecimal("50.0"))))).isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.FactAtLeast("a.n", new BigDecimal("50")),
                Map.of("a.n", FactValue.known(new BigDecimal("49"))))).isEqualTo(Kleene.FALSE);
        assertThat(run(eq("a.n", new BigDecimal("2.0")), Map.of("a.n", FactValue.known(new BigDecimal("2")))))
                .isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.ScopeIncludes("hipaa:164.502"), f)).isEqualTo(Kleene.TRUE);
        assertThat(run(new Predicate.ScopeIncludes("nist:ac-2"), f)).isEqualTo(Kleene.FALSE);
        // Decision 1: an exception is neutral in the body; a TRUE unless makes the effective value FALSE.
        Evaluation ex = PredicateEvaluator.evaluate(
                new Predicate.All(List.of(t, new Predicate.ExceptionClause("hipaa:164.502(b)", t))), f, HIPAA);
        assertThat(ex.body()).isEqualTo(Kleene.TRUE);
        assertThat(ex.unless()).isEqualTo(Kleene.TRUE);
        assertThat(ex.effective()).isEqualTo(Kleene.FALSE);
        Evaluation exUnknown = PredicateEvaluator.evaluate(
                new Predicate.All(List.of(t, new Predicate.ExceptionClause("hipaa:x", u))), f, HIPAA);
        assertThat(exUnknown.effective()).isEqualTo(Kleene.UNKNOWN);
    }

    @Test
    @Tag("DEC-AST")
    void DECAST_aMisplacedExceptionIsRefusedNotEvaluated() {
        Map<String, FactValue> f = Map.of("a.f", FactValue.known(false), "a.b", FactValue.known(false));
        Predicate ex = new Predicate.ExceptionClause("hipaa:164.502(b)", eq("a.b", true));
        assertThatThrownBy(() -> PredicateEvaluator.evaluate(new Predicate.Any(List.of(eq("a.f", true), ex)), f, HIPAA))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("misplaced exception at $.of[1]");
        assertThatThrownBy(() -> PredicateEvaluator.evaluate(new Predicate.Not(ex), f, HIPAA))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("misplaced exception at $.of");
        assertThatThrownBy(() -> PredicateEvaluator.evaluate(
                new Predicate.ExceptionClause("hipaa:x", ex), f, HIPAA))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("misplaced exception");
        assertThat(PredicateEvaluator.evaluate(ex, f, HIPAA).effective()).isEqualTo(Kleene.TRUE);
    }

    @Test
    @Tag("FR-11")
    @Tag("INV-08")
    void FR11_INV08_aTraceRecordsEveryNodeItsValueAndTheFactsItRead() {
        Predicate p = new Predicate.All(List.of(eq("hipaa.covered_entity", true),
                new Predicate.Not(new Predicate.FactExists("hipaa.workforce_size"))));
        Evaluation e = PredicateEvaluator.evaluate(p, Map.of("hipaa.covered_entity", FactValue.known(true)), HIPAA);
        assertThat(e.trace().path()).isEqualTo("$");
        assertThat(e.trace().op()).isEqualTo("all");
        assertThat(e.trace().children()).extracting(TraceNode::path).containsExactly("$.of[0]", "$.of[1]");
        assertThat(e.trace().children().get(0).factsRead()).containsExactly("hipaa.covered_entity");
        assertThat(e.trace().children().get(1).children().get(0).path()).isEqualTo("$.of[1].of");
        assertThat(e.trace().children().get(1).children().get(0).value()).isEqualTo(Kleene.UNKNOWN);
        assertThat(e.factsUsed()).containsExactly("hipaa.covered_entity", "hipaa.workforce_size");
        assertThat(e.missingFacts()).containsExactly("hipaa.workforce_size");
        assertThat(e.matched()).containsExactly("$.of[0]");
        assertThat(e.unmatched()).isEmpty();
        assertThat(PredicateEvaluator.evaluate(p, Map.of("hipaa.covered_entity", FactValue.known(true)), HIPAA))
                .isEqualTo(e);
    }
}
