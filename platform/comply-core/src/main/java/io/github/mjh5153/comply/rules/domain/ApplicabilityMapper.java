package io.github.mjh5153.comply.rules.domain;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Spec §6 result mapping and the deciding-path algorithm (decision 2). */
@Implements({"DOM-03", "AC-09", "INV-09", "SCAN-18", "SCAN-21", "DEC-SCOPE-SEL"})
public final class ApplicabilityMapper {
    /** A String no fact.in or fact.equals can name: a fact's value "other than every listed one". */
    static final String OTHER = "\u0000other";

    private ApplicabilityMapper() {
    }

    public static RuleOutcome map(PublishedRule rule, Map<String, FactValue> facts, ScopeSelection scope,
                                  Set<String> provisionalFacts, Instant evaluatedAt) {
        Evaluation e = PredicateEvaluator.evaluate(rule.predicate(), facts, scope);
        ApplicabilityStatus status = status(rule, e, facts, scope);
        boolean provisional = e.factsUsed().stream().anyMatch(provisionalFacts::contains);
        ReviewStatus review = status == ApplicabilityStatus.REQUIRES_MORE_INFORMATION
                || status == ApplicabilityStatus.POTENTIALLY_APPLICABLE
                || (status != ApplicabilityStatus.OUT_OF_SCOPE && provisional)
                ? ReviewStatus.HUMAN_REVIEW : ReviewStatus.NOT_REQUIRED;
        List<String> locators = new ArrayList<>();
        locators.add(rule.unitLocator());
        for (String l : rule.supportingLocators()) {
            if (!locators.contains(l)) {
                locators.add(l);
            }
        }
        return new RuleOutcome(rule.ruleId(), rule.predicateHash(), status, e.effective(), review, e.trace(),
                e.matched(), e.unmatched(), e.factsUsed(), e.missingFacts(), locators, evaluatedAt,
                PredicateEvaluator.ENGINE_VERSION);
    }

    private static ApplicabilityStatus status(PublishedRule rule, Evaluation e, Map<String, FactValue> facts,
                                              ScopeSelection scope) {
        if (!scope.selects(rule.unitLocator())) {
            return ApplicabilityStatus.OUT_OF_SCOPE;
        }
        if (e.body() == Kleene.TRUE && e.unless() == Kleene.TRUE) {
            return ApplicabilityStatus.EXEMPT;
        }
        if (e.effective() == Kleene.TRUE) {
            return ApplicabilityStatus.APPLICABLE;
        }
        if (e.effective() == Kleene.FALSE) {
            return ApplicabilityStatus.NOT_APPLICABLE;
        }
        for (String missing : e.missingFacts()) {
            if (!onDecidingPath(rule.predicate(), facts, scope, missing)) {
                return ApplicabilityStatus.POTENTIALLY_APPLICABLE;
            }
        }
        return ApplicabilityStatus.REQUIRES_MORE_INFORMATION;
    }

    /** True when some candidate value for fact, all else unchanged, makes the effective value TRUE or FALSE. */
    public static boolean onDecidingPath(Predicate root, Map<String, FactValue> facts, ScopeSelection scope,
                                         String fact) {
        for (FactValue candidate : candidates(root, fact)) {
            Map<String, FactValue> assigned = new HashMap<>(facts);
            assigned.put(fact, candidate);
            if (PredicateEvaluator.evaluate(root, assigned, scope).effective() != Kleene.UNKNOWN) {
                return true;
            }
        }
        return false;
    }

    /**
     * Deterministic candidate values for fact: absent, every boolean, string and numeric value the predicate
     * names, and for numbers also min-1, max+1 and the midpoint of each pair of adjacent distinct sorted thresholds
     * (human ruling 2026-11-28, amending decision 2), so values strictly between thresholds are tried.
     */
    static Set<FactValue> candidates(Predicate root, String fact) {
        Set<FactValue> out = new LinkedHashSet<>();
        out.add(FactValue.ABSENT);
        TreeSet<BigDecimal> thresholds = new TreeSet<>();
        collect(root, fact, out, thresholds);
        if (!thresholds.isEmpty()) {
            out.add(FactValue.known(thresholds.first().subtract(BigDecimal.ONE)));
            out.add(FactValue.known(thresholds.last().add(BigDecimal.ONE)));
            BigDecimal previous = null;
            for (BigDecimal t : thresholds) {
                if (previous != null) {
                    out.add(FactValue.known(previous.add(t).divide(BigDecimal.valueOf(2))));
                }
                previous = t;
            }
        }
        return out;
    }

    private static void collect(Predicate p, String fact, Set<FactValue> out, Set<BigDecimal> thresholds) {
        if (p instanceof Predicate.All all) {
            all.of().forEach(c -> collect(c, fact, out, thresholds));
        } else if (p instanceof Predicate.Any any) {
            any.of().forEach(c -> collect(c, fact, out, thresholds));
        } else if (p instanceof Predicate.Not not) {
            collect(not.of(), fact, out, thresholds);
        } else if (p instanceof Predicate.ExceptionClause ex) {
            collect(ex.unless(), fact, out, thresholds);
        } else if (p instanceof Predicate.FactEquals e && e.fact().equals(fact)) {
            out.add(FactValue.known(e.value()));
            if (e.value() instanceof Boolean b) {
                out.add(FactValue.known(!b));
            } else if (e.value() instanceof BigDecimal d) {
                thresholds.add(d);
                out.add(FactValue.known(d.add(BigDecimal.ONE)));
            } else {
                out.add(FactValue.known(OTHER));
            }
        } else if (p instanceof Predicate.FactIn in && in.fact().equals(fact)) {
            in.values().forEach(v -> out.add(FactValue.known(v)));
            out.add(FactValue.known(OTHER));
        } else if (p instanceof Predicate.FactAtLeast at && at.fact().equals(fact)) {
            thresholds.add(at.min());
            out.add(FactValue.known(at.min()));
            out.add(FactValue.known(at.min().subtract(BigDecimal.ONE)));
        } else if (p instanceof Predicate.FactExists ex && ex.fact().equals(fact)) {
            out.add(FactValue.known(Boolean.TRUE));
        }
    }
}
