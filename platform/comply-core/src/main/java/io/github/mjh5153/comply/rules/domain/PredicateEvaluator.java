package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Pure, deterministic evaluation of predicate/1 (DEC-AST). Every child is evaluated; there is no short-circuit.
 * An exception node is TRUE in the body (the identity of all) and its unless is collected into the evaluation's
 * unless, so it is legal only as the root or a direct operand of all; any other placement throws
 * IllegalArgumentException (human ruling 2026-11-28, amending decision 1). {@link PredicateTypeCheck} rejects the
 * same placements as MISPLACED_EXCEPTION before a rule is published.
 */
@Implements({"DEC-AST", "FR-11", "INV-08", "DOM-03", "TEST-03"})
public final class PredicateEvaluator {
    public static final String ENGINE_VERSION = "engine/1";

    private PredicateEvaluator() {
    }

    public static Evaluation evaluate(Predicate root, Map<String, FactValue> facts, ScopeSelection scope) {
        Walk walk = new Walk(facts, scope);
        TraceNode trace = walk.node(root, "$", true);
        Kleene unless = Kleene.FALSE;
        for (Kleene u : walk.unless) {
            unless = unless.or(u);
        }
        return new Evaluation(trace.value(), unless, trace.value().and(unless.not()), trace,
                List.copyOf(walk.used), List.copyOf(walk.missing), walk.matched, walk.unmatched);
    }

    private static final class Walk {
        private final Map<String, FactValue> facts;
        private final ScopeSelection scope;
        private final List<Kleene> unless = new ArrayList<>();
        private final TreeSet<String> used = new TreeSet<>();
        private final TreeSet<String> missing = new TreeSet<>();
        private final List<String> matched = new ArrayList<>();
        private final List<String> unmatched = new ArrayList<>();

        Walk(Map<String, FactValue> facts, ScopeSelection scope) {
            this.facts = facts;
            this.scope = scope;
        }

        TraceNode node(Predicate p, String path, boolean exceptionAllowed) {
            if (p instanceof Predicate.All all) {
                List<TraceNode> kids = children(all.of(), path, true);
                Kleene v = Kleene.TRUE;
                for (TraceNode k : kids) {
                    v = v.and(k.value());
                }
                return new TraceNode(path, "all", v, List.of(), kids);
            }
            if (p instanceof Predicate.Any any) {
                List<TraceNode> kids = children(any.of(), path, false);
                Kleene v = Kleene.FALSE;
                for (TraceNode k : kids) {
                    v = v.or(k.value());
                }
                return new TraceNode(path, "any", v, List.of(), kids);
            }
            if (p instanceof Predicate.Not not) {
                TraceNode kid = node(not.of(), path + ".of", false);
                return new TraceNode(path, "not", kid.value().not(), List.of(), List.of(kid));
            }
            if (p instanceof Predicate.ExceptionClause ex) {
                if (!exceptionAllowed) {
                    throw new IllegalArgumentException("misplaced exception at " + path
                            + ": an exception is legal only as the root or a direct operand of all");
                }
                TraceNode kid = node(ex.unless(), path + ".unless", false);
                unless.add(kid.value());
                return new TraceNode(path, "exception", Kleene.TRUE, List.of(), List.of(kid));
            }
            if (p instanceof Predicate.ScopeIncludes s) {
                return leaf(path, "scope.includes", Kleene.of(scope.selects(s.locator())), List.of());
            }
            if (p instanceof Predicate.FactEquals e) {
                FactValue v = read(e.fact());
                return leaf(path, "fact.equals", compare(v, k -> same(k, e.value())), List.of(e.fact()));
            }
            if (p instanceof Predicate.FactIn in) {
                FactValue v = read(in.fact());
                return leaf(path, "fact.in", compare(v, k -> k instanceof String s && in.values().contains(s)),
                        List.of(in.fact()));
            }
            if (p instanceof Predicate.FactAtLeast at) {
                FactValue v = read(at.fact());
                return leaf(path, "fact.atLeast",
                        compare(v, k -> k instanceof BigDecimal d && d.compareTo(at.min()) >= 0), List.of(at.fact()));
            }
            if (p instanceof Predicate.FactExists ex) {
                FactValue v = read(ex.fact());
                return leaf(path, "fact.exists", compare(v, k -> true), List.of(ex.fact()));
            }
            throw new IllegalArgumentException("unknown predicate node " + p.getClass().getSimpleName());
        }

        private List<TraceNode> children(List<Predicate> of, String path, boolean exceptionAllowed) {
            List<TraceNode> kids = new ArrayList<>(of.size());
            for (int i = 0; i < of.size(); i++) {
                kids.add(node(of.get(i), path + ".of[" + i + "]", exceptionAllowed));
            }
            return kids;
        }

        private TraceNode leaf(String path, String op, Kleene v, List<String> read) {
            if (v == Kleene.TRUE) {
                matched.add(path);
            } else if (v == Kleene.FALSE) {
                unmatched.add(path);
            }
            return new TraceNode(path, op, v, read, List.of());
        }

        private FactValue read(String fact) {
            used.add(fact);
            FactValue v = facts.get(fact);
            if (v == null || v instanceof FactValue.Unknown) {
                missing.add(fact);
                return FactValue.UNKNOWN;
            }
            return v;
        }

        private static Kleene compare(FactValue v, java.util.function.Predicate<Object> test) {
            if (v instanceof FactValue.Known k) {
                return Kleene.of(test.test(k.value()));
            }
            return v instanceof FactValue.Absent ? Kleene.FALSE : Kleene.UNKNOWN;
        }

        private static boolean same(Object known, Object expected) {
            if (known instanceof BigDecimal a && expected instanceof BigDecimal b) {
                return a.compareTo(b) == 0;
            }
            return known.equals(expected);
        }
    }
}
