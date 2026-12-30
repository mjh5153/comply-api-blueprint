package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Spec §4: the next ruleset from the old and new catalog, the base rules, the draft's accepted proposals and the
 * reviewer's carry decisions. Pure and deterministic; validation, the carry-forward read and publication all call it,
 * so validation predicts publication exactly. RKG-0b: both catalogs pass MembershipCheck first; the crawler unit is
 * canonical.
 */
@Implements({"RKG-01", "RKG-02", "RKG-03", "RKG-04", "RKG-05", "RKG-12", "RKG-13", "RKG-14", "RKG-24"})
public record CarryForwardPlan(List<PlannedRule> rules, List<CarryUnit> decisionUnits, CarryCounts counts,
                               List<FindingCode> findings, List<UUID> droppedCopyRuns) {
    private static final String MISSING = "-";

    public CarryForwardPlan {
        rules = List.copyOf(rules);
        decisionUnits = List.copyOf(decisionUnits);
        findings = List.copyOf(findings);
        droppedCopyRuns = List.copyOf(droppedCopyRuns);
    }

    public List<CarryUnit> pending() {
        return decisionUnits.stream().filter(CarryUnit::pending).toList();
    }

    public List<CarryUnit> decided() {
        return decisionUnits.stream().filter(u -> !u.pending()).toList();
    }

    public static CarryForwardPlan of(CarryForwardInputs in) {
        EnumSet<FindingCode> findings = EnumSet.noneOf(FindingCode.class);
        // RKG-0b: stale copies leave the old catalog's canonical view silently; a base rule still compares the texts of
        // its own run's units, its unit and each supporting unit (ownView). The draft's own stale copy refuses the
        // plan; other stale copies are dropped.
        Map<UUID, Map<String, CatalogUnit>> oldByRun = byRun(in.oldCatalog());
        Map<String, CatalogUnit> oldCatalog = index(MembershipCheck.check(in.oldCatalog(), null).units(), findings);
        MembershipCheck.Result membership = MembershipCheck.check(in.newCatalog(), in.newRunId());
        if (membership.refused()) {
            findings.add(FindingCode.STALE_COPY);
        }
        Map<String, CatalogUnit> newCatalog = index(membership.units(), findings);

        Map<String, List<AcceptedRule>> acceptedByLocator = new TreeMap<>();
        in.accepted().forEach(a -> acceptedByLocator.computeIfAbsent(a.unitLocator(), k -> new ArrayList<>()).add(a));
        Map<String, List<BaseRule>> baseByLocator = new TreeMap<>();
        in.baseRules().forEach(b -> baseByLocator.computeIfAbsent(b.unitLocator(), k -> new ArrayList<>()).add(b));
        if (acceptedByLocator.values().stream().anyMatch(l -> l.size() > 1)
                || baseByLocator.values().stream().anyMatch(l -> l.size() > 1)) {
            findings.add(FindingCode.RULE_UNIT_AMBIGUOUS);
        }
        Map<String, CarryDecision> effective = new HashMap<>();
        for (CarryDecision d : in.decisions()) {
            effective.merge(d.unitLocator(), d, (a, b) -> b.newerThan(a) ? b : a);
        }

        List<PlannedRule> rules = new ArrayList<>();
        List<CarryUnit> units = new ArrayList<>();
        int accepted = 0;
        int carriedIdentical = 0;
        int carriedByDecision = 0;
        int retired = 0;
        int removed = 0;

        for (Map.Entry<String, List<AcceptedRule>> e : acceptedByLocator.entrySet()) {
            AcceptedRule a = e.getValue().get(0);
            rules.add(new PlannedRule(a.proposalId(), a.unitLocator(), in.newRunId(), a.predicateJson(),
                    a.predicateHash(), a.supportingLocators(), RuleOrigin.ACCEPTED, null));
            accepted++;
        }
        for (Map.Entry<String, List<BaseRule>> e : baseByLocator.entrySet()) {
            String locator = e.getKey();
            BaseRule r = e.getValue().get(0);
            if (acceptedByLocator.containsKey(locator)) {
                continue; // replaced by the accepted rule
            }
            CatalogUnit target = newCatalog.get(locator);
            if (target == null) {
                removed++;
                continue;
            }
            if (in.retiredProposals().contains(r.proposalId())) {
                // RKG-24 (owner decision 2026-12-30): a reviewer's retire stands. The rule is dropped quietly: no
                // finding, not planned, and in no count (it is neither a fresh RETIRE needing a decision nor a removed
                // unit). An accepted rule at the locator already took precedence above.
                continue;
            }
            Map<String, CatalogUnit> old = ownView(r, oldCatalog, oldByRun);
            List<String> changed = new ArrayList<>();
            if (!same(locator, old, newCatalog)) {
                changed.add(locator);
            }
            r.supportingLocators().stream().distinct().sorted()
                    .filter(s -> !s.equals(locator) && !same(s, old, newCatalog)).forEach(changed::add);
            if (changed.isEmpty()) {
                rules.add(carried(r, target, RuleOrigin.CARRIED_IDENTICAL));
                carriedIdentical++;
                continue;
            }
            ChangeKind kind = changed.contains(locator) ? ChangeKind.UNIT_CHANGED : ChangeKind.SUPPORT_CHANGED;
            ContentHash hash = baseHash(r, old, newCatalog);
            CarryDecision d = effective.get(locator);
            // Keyed on the originating proposal, not the row: a carry copies the row under a new rule_id (spec §11 k).
            boolean valid = d != null && d.baseProposalId().equals(r.proposalId()) && d.baseHash().equals(hash);
            units.add(new CarryUnit(locator, r, kind, changed, hash, target.runId(), valid ? d : null));
            if (!valid) {
                findings.add(FindingCode.CARRY_DECISION_MISSING);
            } else if (d.choice() == CarryChoice.KEEP) {
                rules.add(carried(r, target, RuleOrigin.CARRIED_BY_DECISION));
                carriedByDecision++;
            } else {
                retired++;
            }
        }
        for (PlannedRule p : rules) {
            if (!newCatalog.keySet().containsAll(p.supportingLocators())) {
                findings.add(FindingCode.LOCATOR_MISSING);
            }
        }
        rules.sort(Comparator.comparing(PlannedRule::unitLocator));
        return new CarryForwardPlan(rules, units,
                new CarryCounts(accepted, carriedIdentical, carriedByDecision, retired, removed), List.copyOf(findings),
                membership.droppedCopyRuns());
    }

    /**
     * sha256 over the base rule's predicate hash and the old and new body hashes of its unit and each supporting
     * locator (sorted). A decision made against another base no longer matches (spec §3).
     */
    public static ContentHash baseHash(BaseRule rule, Map<String, CatalogUnit> oldCatalog,
                                       Map<String, CatalogUnit> newCatalog) {
        StringBuilder s = new StringBuilder("carry/1\n").append(rule.predicateHash().value()).append('\n');
        line(s, rule.unitLocator(), oldCatalog, newCatalog);
        rule.supportingLocators().stream().distinct().sorted().forEach(l -> line(s, l, oldCatalog, newCatalog));
        return ContentHash.of(s.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void line(StringBuilder s, String locator, Map<String, CatalogUnit> oldC, Map<String, CatalogUnit> newC) {
        s.append(locator).append('\t').append(hashOf(oldC, locator)).append('\t').append(hashOf(newC, locator)).append('\n');
    }

    private static String hashOf(Map<String, CatalogUnit> catalog, String locator) {
        CatalogUnit u = catalog.get(locator);
        return u == null ? MISSING : u.bodyHash().value();
    }

    private static boolean same(String locator, Map<String, CatalogUnit> oldC, Map<String, CatalogUnit> newC) {
        CatalogUnit a = oldC.get(locator);
        CatalogUnit b = newC.get(locator);
        return a != null && b != null && a.bodyHash().equals(b.bodyHash());
    }

    private static PlannedRule carried(BaseRule r, CatalogUnit target, RuleOrigin origin) {
        return new PlannedRule(r.proposalId(), r.unitLocator(), target.runId(), r.predicateJson(), r.predicateHash(),
                r.supportingLocators(), origin, r.ruleId());
    }

    /** One unit per locator. Same text twice: the crawler unit is kept. Different text: DUPLICATE_CITATION. */
    private static Map<String, CatalogUnit> index(List<CatalogUnit> units, EnumSet<FindingCode> findings) {
        Map<String, CatalogUnit> byLocator = new LinkedHashMap<>();
        for (CatalogUnit u : units) {
            CatalogUnit prior = byLocator.get(u.locator());
            if (prior == null) {
                byLocator.put(u.locator(), u);
            } else if (!prior.bodyHash().equals(u.bodyHash())) {
                findings.add(FindingCode.DUPLICATE_CITATION);
            } else if (prior.copy() && !u.copy()) {
                byLocator.put(u.locator(), u);
            }
        }
        return byLocator;
    }

    private static Map<UUID, Map<String, CatalogUnit>> byRun(List<CatalogUnit> units) {
        Map<UUID, Map<String, CatalogUnit>> byRun = new HashMap<>();
        units.forEach(u -> byRun.computeIfAbsent(u.runId(), k -> new HashMap<>()).putIfAbsent(u.locator(), u));
        return byRun;
    }

    /**
     * The canonical old catalog, with the rule's own unit and each supporting unit taken from the rule's own run when
     * that run holds it with different text: the rule was accepted against its own run's text (spec §4).
     */
    private static Map<String, CatalogUnit> ownView(BaseRule r, Map<String, CatalogUnit> canonical,
                                                    Map<UUID, Map<String, CatalogUnit>> byRun) {
        Map<String, CatalogUnit> ownRun = byRun.getOrDefault(r.runId(), Map.of());
        Map<String, CatalogUnit> view = canonical;
        List<String> locators = new ArrayList<>();
        locators.add(r.unitLocator());
        locators.addAll(r.supportingLocators());
        for (String locator : locators) {
            CatalogUnit own = ownRun.get(locator);
            CatalogUnit shown = canonical.get(locator);
            if (own == null || (shown != null && shown.bodyHash().equals(own.bodyHash()))) {
                continue;
            }
            if (view == canonical) {
                view = new HashMap<>(canonical);
            }
            view.put(locator, own);
        }
        return view;
    }
}
