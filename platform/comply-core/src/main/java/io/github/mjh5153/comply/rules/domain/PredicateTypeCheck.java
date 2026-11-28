package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

@Implements({"AGT-14", "DATA-34"})
public final class PredicateTypeCheck {
    public static final int MAX_DEPTH = 16;
    public static final int MAX_NODES = 200;

    private PredicateTypeCheck() {
    }

    /** Findings in tree order, de-duplicated; a limit breach is the only finding returned. */
    public static List<PredicateFinding> check(Predicate root, Map<String, FactDefinition> facts, Set<String> locators) {
        int[] nodes = {0};
        int depth = depth(root, nodes);
        if (depth > MAX_DEPTH) {
            return List.of(new PredicateFinding(PredicateFinding.Kind.DEPTH_EXCEEDED, null));
        }
        if (nodes[0] > MAX_NODES) {
            return List.of(new PredicateFinding(PredicateFinding.Kind.NODES_EXCEEDED, null));
        }
        Set<PredicateFinding> out = new LinkedHashSet<>();
        walk(root, true, facts, locators, out);
        return List.copyOf(out);
    }

    /** Every fact a predicate names, sorted; rule-proposal/1 requires requiredFacts to equal this set. */
    public static Set<String> factsOf(Predicate p) {
        Set<String> out = new TreeSet<>();
        collectFacts(p, out);
        return out;
    }

    private static int depth(Predicate p, int[] nodes) {
        nodes[0]++;
        int child = 0;
        for (Predicate c : children(p)) {
            child = Math.max(child, depth(c, nodes));
        }
        return child + 1;
    }

    private static List<Predicate> children(Predicate p) {
        if (p instanceof Predicate.All all) {
            return all.of();
        }
        if (p instanceof Predicate.Any any) {
            return any.of();
        }
        if (p instanceof Predicate.Not not) {
            return List.of(not.of());
        }
        if (p instanceof Predicate.ExceptionClause e) {
            return List.of(e.unless());
        }
        return List.of();
    }

    /**
     * exceptionAllowed: an exception node is legal only as the root or as a direct operand of all (DEC-AST,
     * decision 1 as amended 2026-11-28); every other placement is MISPLACED_EXCEPTION.
     */
    private static void walk(Predicate p, boolean exceptionAllowed, Map<String, FactDefinition> facts,
            Set<String> locators, Set<PredicateFinding> out) {
        if (p instanceof Predicate.FactEquals eq) {
            fact(eq.fact(), facts, out).ifPresent(d -> {
                boolean ok = d.type() == FactType.BOOLEAN ? eq.value() instanceof Boolean
                        : d.type() == FactType.NUMBER ? eq.value() instanceof BigDecimal
                        : eq.value() instanceof String;
                if (!ok) {
                    out.add(new PredicateFinding(PredicateFinding.Kind.TYPE_MISMATCH, eq.fact()));
                } else if (d.type() == FactType.ENUM && !d.allowedValues().contains(eq.value())) {
                    out.add(new PredicateFinding(PredicateFinding.Kind.VALUE_NOT_ALLOWED, eq.fact()));
                }
            });
        } else if (p instanceof Predicate.FactIn in) {
            fact(in.fact(), facts, out).ifPresent(d -> {
                if (d.type() != FactType.ENUM && d.type() != FactType.STRING) {
                    out.add(new PredicateFinding(PredicateFinding.Kind.TYPE_MISMATCH, in.fact()));
                } else if (d.type() == FactType.ENUM && !d.allowedValues().containsAll(in.values())) {
                    out.add(new PredicateFinding(PredicateFinding.Kind.VALUE_NOT_ALLOWED, in.fact()));
                }
            });
        } else if (p instanceof Predicate.FactExists ex) {
            fact(ex.fact(), facts, out);
        } else if (p instanceof Predicate.FactAtLeast min) {
            fact(min.fact(), facts, out).ifPresent(d -> {
                if (d.type() != FactType.NUMBER) {
                    out.add(new PredicateFinding(PredicateFinding.Kind.TYPE_MISMATCH, min.fact()));
                }
            });
        } else if (p instanceof Predicate.ScopeIncludes scope) {
            locator(scope.locator(), locators, out);
        } else if (p instanceof Predicate.ExceptionClause e) {
            if (!exceptionAllowed) {
                out.add(new PredicateFinding(PredicateFinding.Kind.MISPLACED_EXCEPTION, e.locator()));
            }
            locator(e.locator(), locators, out);
        }
        boolean childAllowed = p instanceof Predicate.All;
        for (Predicate c : children(p)) {
            walk(c, childAllowed, facts, locators, out);
        }
    }

    private static Optional<FactDefinition> fact(String id, Map<String, FactDefinition> facts,
            Set<PredicateFinding> out) {
        FactDefinition d = facts.get(id);
        if (d == null) {
            out.add(new PredicateFinding(PredicateFinding.Kind.FACT_UNDEFINED, id));
        }
        return Optional.ofNullable(d);
    }

    private static void locator(String locator, Set<String> locators, Set<PredicateFinding> out) {
        if (!locators.contains(locator)) {
            out.add(new PredicateFinding(PredicateFinding.Kind.LOCATOR_UNKNOWN, locator));
        }
    }

    private static void collectFacts(Predicate p, Set<String> out) {
        if (p instanceof Predicate.FactEquals eq) {
            out.add(eq.fact());
        } else if (p instanceof Predicate.FactIn in) {
            out.add(in.fact());
        } else if (p instanceof Predicate.FactExists ex) {
            out.add(ex.fact());
        } else if (p instanceof Predicate.FactAtLeast min) {
            out.add(min.fact());
        }
        for (Predicate c : children(p)) {
            collectFacts(c, out);
        }
    }
}
