package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;

/** RKG-0 scorers (spec §6). Expected results are matched to outputs by step. */
@Implements({"RKG-11", "RKG-25"})
public final class Scorers {
    private Scorers() {
    }

    public static List<Scorer> all() {
        return List.of(
                scorer("rules_after_match", "rules", (e, o) -> sameSet(e.get("rules"), o.get("rules"))),
                scorer("publish_outcome_match", null, (e, o) -> sameSet(e.get("outcome"), o.get("outcome"))
                        && sameSet(e.get("error"), o.get("error"))),
                scorer("findings_match", null, (e, o) -> sameSet(e.get("findings"), o.get("findings"))),
                scorer("rule_count_consistent", null, (e, o) -> !o.has("rules") || o.get("rules").isNull()
                        || (o.has("ruleCount") && o.get("ruleCount").asInt() == o.get("rules").size())),
                countsScorer(),
                scorer("diff_match", "diff", (e, o) -> sameSet(e.path("diff").get("units"), o.path("diff").get("units"))
                        && sameSet(e.path("diff").get("rules"), o.path("diff").get("rules"))
                        && sameSet(e.path("diff").get("candidates"), o.path("diff").get("candidates"))),
                forbidden(),
                history());
    }

    /** Counts are scored separately from rule identity, so a wrong count is reported on its own. */
    private static Scorer countsScorer() {
        return scorer("rules_after_match.counts", "counts", (e, o) -> sameSet(e.get("counts"), o.get("counts")));
    }

    /**
     * @param requiredExpectation the expectation field a step must carry for this scorer to apply; a step whose
     *                            expectation omits it is skipped. {@code null} means the scorer always applies.
     */
    private static Scorer scorer(String name, String requiredExpectation, BiPredicate<JsonNode, JsonNode> perStep) {
        return new Scorer() {
            public String name() { return name; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode outputs) {
                if (outputs == null || outputs.isMissingNode() || outputs.isNull()) {
                    return Feedback.fail(name, "no output");
                }
                JsonNode expectedResults = c.expectations().path("results");
                if (!expectedResults.isArray() || expectedResults.isEmpty()) {
                    return Feedback.fail(name, "no expectations");
                }
                Map<Integer, JsonNode> actual = byStep(outputs.get("results"));
                int scored = 0;
                for (JsonNode expected : expectedResults) {
                    int step = expected.get("step").asInt();
                    JsonNode got = actual.get(step);
                    if (got == null) {
                        return Feedback.fail(name, "step " + step + " has no result");
                    }
                    if (requiredExpectation != null && !expected.has(requiredExpectation)) {
                        continue;
                    }
                    scored++;
                    if (!perStep.test(expected, got)) {
                        return Feedback.fail(name, "step " + step + " differs");
                    }
                }
                return scored == 0 ? Feedback.skipped(name, requiredExpectation + " not expected") : Feedback.pass(name);
            }
        };
    }

    /**
     * Forbidden rules must be absent from the case's final ruleset: the rules of its last successful publish, release
     * or legacyRelease. Earlier publications may legitimately hold them (carry-004 first publishes nist:ac-1 low, then
     * replaces it), so they are not checked.
     */
    private static Scorer forbidden() {
        return new Scorer() {
            public String name() { return "no_forbidden_rules"; }
            public String version() { return "3"; }
            public Feedback score(EvalCase c, JsonNode outputs) {
                if (outputs == null || !outputs.has("results")) {
                    return Feedback.fail(name(), "no output");
                }
                JsonNode last = null;
                for (JsonNode r : outputs.get("results")) {
                    if (List.of("publish", "release", "legacyRelease").contains(r.path("op").asText())
                            && "SUCCEEDED".equals(r.path("outcome").asText())) {
                        last = r;
                    }
                }
                if (last == null) {
                    return c.expectations().path("forbiddenRules").isEmpty() ? Feedback.pass(name())
                            : Feedback.skipped(name(), "no successful publication to check forbidden rules in");
                }
                for (JsonNode f : c.expectations().path("forbiddenRules")) {
                    for (JsonNode rule : last.path("rules")) {
                        if (rule.path("unitLocator").equals(f.path("unitLocator"))
                                && rule.path("predicate").equals(f.path("predicate"))) {
                            return Feedback.fail(name(), "forbidden rule in the final ruleset (step "
                                    + last.path("step").asInt() + ")");
                        }
                    }
                }
                return Feedback.pass(name());
            }
        };
    }

    private static Scorer history() {
        return new Scorer() {
            public String name() { return "history_immutable"; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode outputs) {
                if (outputs == null || !outputs.has("history")) {
                    return Feedback.fail(name(), "no history");
                }
                JsonNode at = outputs.get("history").path("atPublish");
                JsonNode end = outputs.get("history").path("atEnd");
                if (!at.isObject() || !end.isObject()) {
                    return Feedback.fail(name(), "history.atPublish or history.atEnd is missing");
                }
                for (JsonNode r : outputs.path("results")) {
                    String op = r.path("op").asText();
                    JsonNode id = r.path("rulesetVersionId");
                    if (List.of("publish", "release", "legacyRelease").contains(op)
                            && "SUCCEEDED".equals(r.path("outcome").asText()) && id.isTextual()
                            && !at.has(id.asText())) {
                        return Feedback.fail(name(), "ruleset " + id.asText() + " has no atPublish hash");
                    }
                }
                for (Iterator<String> it = at.fieldNames(); it.hasNext(); ) {
                    String id = it.next();
                    if (!at.get(id).equals(end.get(id))) {
                        return Feedback.fail(name(), "ruleset " + id + " changed after publication");
                    }
                }
                return Feedback.pass(name());
            }
        };
    }

    private static Map<Integer, JsonNode> byStep(JsonNode results) {
        Map<Integer, JsonNode> m = new HashMap<>();
        if (results != null) {
            results.forEach(r -> m.put(r.get("step").asInt(), r));
        }
        return m;
    }

    /**
     * Arrays compare as multisets (order-free); objects and scalars by equality. A missing field and a JSON null
     * are the same thing (nothing there); one side empty and the other not is unequal.
     */
    static boolean sameSet(JsonNode expected, JsonNode actual) {
        boolean expectedAbsent = expected == null || expected.isMissingNode() || expected.isNull();
        boolean actualAbsent = actual == null || actual.isMissingNode() || actual.isNull();
        if (expectedAbsent || actualAbsent) {
            return expectedAbsent && actualAbsent;
        }
        if (expected.isArray() && actual.isArray()) {
            List<JsonNode> remaining = new ArrayList<>();
            actual.forEach(remaining::add);
            for (JsonNode e : expected) {
                if (!remaining.remove(e)) {
                    return false;
                }
            }
            return remaining.isEmpty();
        }
        return expected.equals(actual);
    }
}
