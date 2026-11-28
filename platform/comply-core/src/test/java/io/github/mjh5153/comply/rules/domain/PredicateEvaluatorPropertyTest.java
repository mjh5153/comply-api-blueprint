package io.github.mjh5153.comply.rules.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Seeded generator, no property-testing library: seeds 0..499, each a fresh Random(seed). */
@Implements({"TEST-03", "DEC-AST"})
class PredicateEvaluatorPropertyTest {
    private static final ScopeSelection SCOPE = new ScopeSelection(List.of("hipaa"), List.of());
    private static final String[] BOOLS = {"p.b0", "p.b1", "p.b2"};
    private static final String[] STRINGS = {"X", "Y", "Z"};

    private static Kleene body(Predicate p, Map<String, FactValue> f) {
        return PredicateEvaluator.evaluate(p, f, SCOPE).body();
    }

    private static BigDecimal number(Random r) {
        return BigDecimal.valueOf(r.nextInt(21));
    }

    private static Predicate gen(Random r, int depth, boolean withExceptions) {
        // An exception is legal only as the root or a direct operand of all (DEC-AST), so it is injected there.
        int kinds = depth <= 0 ? 6 : 8;
        switch (r.nextInt(kinds)) {
            case 0:
                return new Predicate.FactEquals(BOOLS[r.nextInt(3)], r.nextBoolean());
            case 1:
                return new Predicate.FactEquals("p.s", STRINGS[r.nextInt(3)]);
            case 2:
                return new Predicate.FactIn("p.s", List.of(STRINGS[r.nextInt(3)], STRINGS[r.nextInt(3)]));
            case 3:
                return new Predicate.FactAtLeast("p.n", number(r));
            case 4:
                return new Predicate.FactExists(r.nextBoolean() ? BOOLS[r.nextInt(3)] : "p.n");
            case 5:
                return new Predicate.ScopeIncludes(r.nextBoolean() ? "hipaa:1" : "nist:1");
            case 6:
                return new Predicate.Not(gen(r, depth - 1, withExceptions));
            case 7:
                List<Predicate> kids = new ArrayList<>();
                int n = 1 + r.nextInt(3);
                for (int i = 0; i < n; i++) {
                    kids.add(gen(r, depth - 1, withExceptions));
                }
                if (r.nextBoolean()) {
                    if (withExceptions && r.nextInt(3) == 0) {
                        kids.add(new Predicate.ExceptionClause("hipaa:1(b)", gen(r, depth - 1, withExceptions)));
                    }
                    return new Predicate.All(kids);
                }
                return new Predicate.Any(kids);
            default:
                throw new IllegalStateException("unreachable");
        }
    }

    private static Map<String, FactValue> facts(Random r) {
        Map<String, FactValue> f = new HashMap<>();
        for (String b : BOOLS) {
            put(f, r, b, FactValue.known(r.nextBoolean()));
        }
        put(f, r, "p.s", FactValue.known(STRINGS[r.nextInt(3)]));
        put(f, r, "p.n", FactValue.known(number(r)));
        return f;
    }

    private static void put(Map<String, FactValue> f, Random r, String fact, FactValue known) {
        switch (r.nextInt(4)) {
            case 0:
                break;
            case 1:
                f.put(fact, FactValue.UNKNOWN);
                break;
            case 2:
                f.put(fact, FactValue.ABSENT);
                break;
            default:
                f.put(fact, known);
        }
    }

    @Test
    @Tag("TEST-03")
    void TEST03_evaluationIsDeterministicAndKleeneLawsHold() {
        for (int seed = 0; seed < 500; seed++) {
            Random r = new Random(seed);
            Predicate a = gen(r, 4, false), b = gen(r, 4, false);
            Map<String, FactValue> f = facts(r);
            Evaluation once = PredicateEvaluator.evaluate(a, f, SCOPE);
            assertThat(PredicateEvaluator.evaluate(a, new TreeMap<>(f), SCOPE)).as("seed %d", seed).isEqualTo(once);
            Kleene va = body(a, f), vb = body(b, f);
            assertThat(body(new Predicate.All(List.of(a, b)), f)).as("seed %d", seed).isEqualTo(va.and(vb))
                    .isEqualTo(body(new Predicate.All(List.of(b, a)), f));
            assertThat(body(new Predicate.Any(List.of(a, b)), f)).as("seed %d", seed).isEqualTo(va.or(vb));
            assertThat(body(new Predicate.Not(new Predicate.Not(a)), f)).as("seed %d", seed).isEqualTo(va);
            assertThat(body(new Predicate.Not(new Predicate.All(List.of(a, b))), f)).as("seed %d", seed)
                    .isEqualTo(body(new Predicate.Any(List.of(new Predicate.Not(a), new Predicate.Not(b))), f));
        }
    }

    @Test
    @Tag("TEST-03")
    void TEST03_assertingAMissingFactNeverFlipsAKnownRoot() {
        for (int seed = 0; seed < 500; seed++) {
            Random r = new Random(seed);
            Predicate p = gen(r, 4, true);
            if (r.nextInt(4) == 0) {
                p = new Predicate.ExceptionClause("hipaa:1(b)", p);
            }
            Map<String, FactValue> f = facts(r);
            Evaluation e = PredicateEvaluator.evaluate(p, f, SCOPE);
            if (e.effective() == Kleene.UNKNOWN) {
                continue;
            }
            for (String missing : e.missingFacts()) {
                for (FactValue candidate : List.of(FactValue.ABSENT, FactValue.known(true), FactValue.known(false),
                        FactValue.known("X"), FactValue.known("Q"), FactValue.known(BigDecimal.ZERO),
                        FactValue.known(new BigDecimal("20")))) {
                    Map<String, FactValue> more = new HashMap<>(f);
                    more.put(missing, candidate);
                    assertThat(PredicateEvaluator.evaluate(p, more, SCOPE).effective())
                            .as("seed %d fact %s", seed, missing).isEqualTo(e.effective());
                }
            }
        }
    }
}
