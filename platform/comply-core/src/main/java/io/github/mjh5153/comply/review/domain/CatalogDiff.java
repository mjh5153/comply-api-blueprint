package io.github.mjh5153.comply.review.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Spec §4–§7: the deterministic difference between two catalog sides and two rulesets. Pure: no database, no clock.
 * Sides are reduced to their canonical view first (RKG-0b: crawler units win, identical copies collapse, stale copy
 * runs are dropped), so dev copies never produce rows.
 */
@Implements({"RKG-16", "RKG-17", "RKG-18", "RKG-19", "RKG-20"})
public final class CatalogDiff {
    public static final int NORMALIZER_VERSION = 1;
    private static final String NONE = "-";

    private CatalogDiff() {
    }

    public static ContentHash textHash(String normalizedText) {
        return ContentHash.of(normalizedText.getBytes(StandardCharsets.UTF_8));
    }

    public static DiffResult compute(DiffInputs in) {
        Map<String, DiffUnit> before = canonical(in.before());
        Map<String, DiffUnit> after = canonical(in.after());
        Map<UUID, DiffRun> runs = new HashMap<>();
        in.before().runs().forEach(r -> runs.put(r.runId(), r));
        in.after().runs().forEach(r -> runs.put(r.runId(), r));
        Set<String> reordered = reordered(before, after);

        List<DiffUnitRow> units = new ArrayList<>();
        Set<String> locators = new TreeSet<>(before.keySet());
        locators.addAll(after.keySet());
        for (String l : locators) {
            DiffUnit b = before.get(l);
            DiffUnit a = after.get(l);
            boolean moved = b != null && a != null && !Objects.equals(b.parent(), a.parent());
            boolean re = reordered.contains(l);
            UnitChange change;
            if (b == null) {
                change = UnitChange.ADDED;
            } else if (a == null) {
                change = UnitChange.REMOVED;
            } else if (b.bodyHash().equals(a.bodyHash()) && b.kind().equals(a.kind())) {
                if (!moved && !re) {
                    continue;
                }
                change = UnitChange.UNCHANGED_TEXT;
            } else if (b.kind().equals(a.kind()) && b.formatHash() != null && b.formatHash().equals(a.formatHash())) {
                change = UnitChange.FORMAT_ONLY;
            } else {
                change = UnitChange.TEXT_CHANGED;
            }
            DiffUnit dated = a != null ? a : b;
            units.add(new DiffUnitRow(l, change, moved, re, b == null ? null : b.runId(), a == null ? null : a.runId(),
                    b == null ? null : b.bodyHash(), a == null ? null : a.bodyHash(), b == null ? null : b.parent(),
                    a == null ? null : a.parent(), b == null ? null : b.kind(), a == null ? null : a.kind(),
                    flag(runs.get(dated.runId()), in.publishedAt())));
        }
        List<DiffCandidate> candidates = candidates(before, after, units);
        List<DiffRuleRow> rules = rules(in.beforeRules(), in.afterRules(), in.legacyRules());
        List<DiffRunRow> runRows = new ArrayList<>();
        in.before().runs().stream().sorted(Comparator.comparing(r -> r.runId().toString()))
                .forEach(r -> runRows.add(runRow("BEFORE", r)));
        in.after().runs().stream().sorted(Comparator.comparing(r -> r.runId().toString()))
                .forEach(r -> runRows.add(runRow("AFTER", r)));
        DiffCounts counts = counts(units, rules, candidates);
        return new DiffResult(units, rules, candidates, runRows, counts, hash(units, rules, candidates, runRows));
    }

    /** One unit per locator: the crawler unit first, then by run id, after MembershipCheck drops stale copy runs. */
    static Map<String, DiffUnit> canonical(DiffSide side) {
        Set<UUID> kept = MembershipCheck.check(side.units().stream().map(DiffUnit::catalogUnit).toList(), null)
                .units().stream().map(CatalogUnit::runId).collect(Collectors.toSet());
        Map<String, DiffUnit> byLocator = new TreeMap<>();
        side.units().stream().filter(u -> kept.contains(u.runId()))
                .sorted(Comparator.comparing(DiffUnit::copy).thenComparing(u -> u.runId().toString()))
                .forEach(u -> byLocator.putIfAbsent(u.locator(), u));
        return byLocator;
    }

    /** Units whose rank among the siblings present on both sides under the same parent changed (clarification 3). */
    static Set<String> reordered(Map<String, DiffUnit> before, Map<String, DiffUnit> after) {
        Map<String, List<String>> common = new TreeMap<>();
        for (Map.Entry<String, DiffUnit> e : before.entrySet()) {
            DiffUnit a = after.get(e.getKey());
            if (a != null && Objects.equals(e.getValue().parent(), a.parent())) {
                common.computeIfAbsent(String.valueOf(a.parent()), k -> new ArrayList<>()).add(e.getKey());
            }
        }
        Set<String> out = new TreeSet<>();
        for (List<String> group : common.values()) {
            List<String> byBefore = group.stream()
                    .sorted(Comparator.comparingInt((String l) -> before.get(l).ordinal()).thenComparing(l -> l)).toList();
            List<String> byAfter = group.stream()
                    .sorted(Comparator.comparingInt((String l) -> after.get(l).ordinal()).thenComparing(l -> l)).toList();
            for (int i = 0; i < byBefore.size(); i++) {
                if (!byBefore.get(i).equals(byAfter.get(i))) {
                    out.add(byBefore.get(i));
                }
            }
        }
        return out;
    }

    static EffectiveFlag flag(DiffRun run, Instant at) {
        if (run == null || run.effective() == null) {
            return EffectiveFlag.EFFECTIVE_UNKNOWN;
        }
        return run.effective().isAfter(at) ? EffectiveFlag.FUTURE_EFFECTIVE : null;
    }

    static List<DiffCandidate> candidates(Map<String, DiffUnit> before, Map<String, DiffUnit> after,
                                          List<DiffUnitRow> rows) {
        List<DiffUnit> removed = rows.stream().filter(r -> r.change() == UnitChange.REMOVED)
                .map(r -> before.get(r.locator())).filter(CatalogDiff::hasText).toList();
        List<DiffUnit> added = rows.stream().filter(r -> r.change() == UnitChange.ADDED)
                .map(r -> after.get(r.locator())).filter(CatalogDiff::hasText).toList();
        Map<String, List<String>> removedByText = new TreeMap<>();
        removed.forEach(u -> removedByText.computeIfAbsent(u.normalizedText(), k -> new ArrayList<>()).add(u.locator()));
        Map<String, List<String>> addedByText = new TreeMap<>();
        added.forEach(u -> addedByText.computeIfAbsent(u.normalizedText(), k -> new ArrayList<>()).add(u.locator()));

        Set<DiffCandidate> out = new LinkedHashSet<>();
        Set<String> paired = new HashSet<>();
        for (Map.Entry<String, List<String>> e : removedByText.entrySet()) {
            List<String> match = addedByText.get(e.getKey());
            if (match != null) {
                out.add(new DiffCandidate(CandidateKind.RENUMBER, sorted(e.getValue()), sorted(match),
                        textHash(e.getKey())));
                paired.addAll(e.getValue());
                paired.addAll(match);
            }
        }
        Map<String, List<DiffUnit>> addedByParent = byParent(added, paired);
        Map<String, List<DiffUnit>> removedByParent = byParent(removed, paired);
        for (DiffUnit whole : removed) {
            if (!paired.contains(whole.locator())) {
                addedByParent.values().forEach(g -> windows(g, whole, true, out));
            }
        }
        for (DiffUnit whole : added) {
            if (!paired.contains(whole.locator())) {
                removedByParent.values().forEach(g -> windows(g, whole, false, out));
            }
        }
        return out.stream().sorted(Comparator.comparing((DiffCandidate c) -> c.kind())
                .thenComparing(c -> String.join("\u0000", c.removedLocators()))
                .thenComparing(c -> String.join("\u0000", c.addedLocators()))).toList();
    }

    private static boolean hasText(DiffUnit u) {
        return u != null && u.normalizedText() != null && !u.normalizedText().isEmpty();
    }

    private static List<String> sorted(List<String> l) {
        return l.stream().sorted().toList();
    }

    private static Map<String, List<DiffUnit>> byParent(List<DiffUnit> units, Set<String> paired) {
        Map<String, List<DiffUnit>> out = new TreeMap<>();
        units.stream().filter(u -> !paired.contains(u.locator()))
                .sorted(Comparator.comparingInt(DiffUnit::ordinal).thenComparing(DiffUnit::locator))
                .forEach(u -> out.computeIfAbsent(String.valueOf(u.parent()), k -> new ArrayList<>()).add(u));
        return out;
    }

    /** Two or more adjacent units of one parent whose joined texts equal the whole unit's text, in order. */
    private static void windows(List<DiffUnit> group, DiffUnit whole, boolean split, Set<DiffCandidate> out) {
        String target = whole.normalizedText();
        for (int i = 0; i < group.size(); i++) {
            StringBuilder acc = new StringBuilder(group.get(i).normalizedText());
            for (int j = i + 1; j < group.size() && acc.length() < target.length(); j++) {
                acc.append(' ').append(group.get(j).normalizedText());
                if (acc.toString().equals(target)) {
                    List<String> parts = group.subList(i, j + 1).stream().map(DiffUnit::locator).toList();
                    out.add(split
                            ? new DiffCandidate(CandidateKind.SPLIT, List.of(whole.locator()), parts, textHash(target))
                            : new DiffCandidate(CandidateKind.MERGE, parts, List.of(whole.locator()), textHash(target)));
                }
            }
        }
    }

    static List<DiffRuleRow> rules(List<DiffRule> beforeRules, List<DiffRule> afterRules, boolean legacy) {
        Map<String, DiffRule> b = byLocator(beforeRules);
        Map<String, DiffRule> a = byLocator(afterRules);
        Set<String> locators = new TreeSet<>(b.keySet());
        locators.addAll(a.keySet());
        List<DiffRuleRow> rows = new ArrayList<>();
        for (String l : locators) {
            DiffRule br = b.get(l);
            DiffRule ar = a.get(l);
            RuleChange c;
            if (ar == null) {
                c = legacy ? RuleChange.NOT_CARRIED : RuleChange.RETIRED;
            } else if (legacy) {
                c = br == null ? RuleChange.NEW
                        : br.predicateHash().equals(ar.predicateHash()) ? RuleChange.CARRIED_IDENTICAL
                        : RuleChange.PREDICATE_CHANGED;
            } else if (ar.origin() == RuleOrigin.CARRIED_IDENTICAL) {
                c = RuleChange.CARRIED_IDENTICAL;
            } else if (ar.origin() == RuleOrigin.CARRIED_BY_DECISION) {
                c = RuleChange.CARRIED_BY_DECISION;
            } else if (br == null) {
                c = RuleChange.NEW;
            } else {
                c = br.predicateHash().equals(ar.predicateHash()) ? RuleChange.REACCEPTED : RuleChange.PREDICATE_CHANGED;
            }
            rows.add(new DiffRuleRow(l, c, br == null ? null : br.ruleId(), ar == null ? null : ar.ruleId(),
                    br == null ? null : br.predicateHash(), ar == null ? null : ar.predicateHash()));
        }
        return rows;
    }

    private static Map<String, DiffRule> byLocator(List<DiffRule> rules) {
        Map<String, DiffRule> out = new TreeMap<>();
        for (DiffRule r : rules) {
            if (out.put(r.unitLocator(), r) != null) {
                throw new IllegalArgumentException("two rules for one locator in a ruleset");
            }
        }
        return out;
    }

    private static DiffRunRow runRow(String side, DiffRun r) {
        return new DiffRunRow(side, r.runId(), r.sourceId(), r.requestKey(), r.published(), r.effective());
    }

    static DiffCounts counts(List<DiffUnitRow> u, List<DiffRuleRow> r, List<DiffCandidate> c) {
        return new DiffCounts(count(u, UnitChange.ADDED), count(u, UnitChange.REMOVED),
                count(u, UnitChange.TEXT_CHANGED), count(u, UnitChange.FORMAT_ONLY),
                (int) u.stream().filter(DiffUnitRow::moved).count(),
                rules(r, RuleChange.NEW), rules(r, RuleChange.CARRIED_IDENTICAL) + rules(r, RuleChange.CARRIED_BY_DECISION),
                rules(r, RuleChange.PREDICATE_CHANGED), rules(r, RuleChange.REACCEPTED), rules(r, RuleChange.RETIRED),
                rules(r, RuleChange.NOT_CARRIED), c.size());
    }

    private static int count(List<DiffUnitRow> rows, UnitChange k) {
        return (int) rows.stream().filter(x -> x.change() == k).count();
    }

    private static int rules(List<DiffRuleRow> rows, RuleChange k) {
        return (int) rows.stream().filter(x -> x.change() == k).count();
    }

    /** sha256 over one line per row, in result order; rule ids are excluded (unknown until insert). */
    static ContentHash hash(List<DiffUnitRow> units, List<DiffRuleRow> rules, List<DiffCandidate> candidates,
                            List<DiffRunRow> runs) {
        StringBuilder s = new StringBuilder("catalog-diff/").append(NORMALIZER_VERSION).append('\n');
        for (DiffUnitRow u : units) {
            s.append(String.join("|", "U", u.locator(), u.change().name(), String.valueOf(u.moved()),
                    String.valueOf(u.reordered()), str(u.beforeRunId()), str(u.afterRunId()), str(u.beforeBodyHash()),
                    str(u.afterBodyHash()), str(u.beforeParent()), str(u.afterParent()), str(u.beforeKind()),
                    str(u.afterKind()), str(u.effectiveFlag()))).append('\n');
        }
        for (DiffRuleRow r : rules) {
            s.append(String.join("|", "R", r.unitLocator(), r.change().name(), str(r.beforePredicateHash()),
                    str(r.afterPredicateHash()))).append('\n');
        }
        for (DiffCandidate c : candidates) {
            s.append(String.join("|", "C", c.kind().name(), String.join(",", c.removedLocators()),
                    String.join(",", c.addedLocators()), c.normalizedHash().value())).append('\n');
        }
        for (DiffRunRow r : runs) {
            s.append(String.join("|", "X", r.side(), r.runId().toString(), r.sourceId(), r.requestKey(),
                    str(r.published()), str(r.effective()))).append('\n');
        }
        return ContentHash.of(s.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String str(Object o) {
        if (o == null) {
            return NONE;
        }
        return o instanceof ContentHash h ? h.value() : o.toString();
    }
}
