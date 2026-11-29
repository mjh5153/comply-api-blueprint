package io.github.mjh5153.comply.explanation.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.RuleEvidence;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Builds the model input from a stored result and its evidence bundle, and from nothing else (AGT-19). The input
 * holds no tenant id, no context or scope version and no fact value: a rule carries its status, trace shape, matched
 * paths, missing fact names and locators; the evidence holds only the clauses some outcome cites.
 */
@Implements({"AGT-19"})
public final class ExplanationInputs {
    private ExplanationInputs() {
    }

    public static ExplanationInput build(ScanResult result, Optional<EvidenceBundle> bundle) {
        List<RuleOutcome> outcomes = result.outcomes().stream()
                .sorted(Comparator.comparing(RuleOutcome::ruleId)).toList();
        List<RuleEvidence> rules = new ArrayList<>();
        Map<String, String> evidence = new TreeMap<>();
        for (RuleOutcome o : outcomes) {
            List<String> trace = new ArrayList<>();
            trace(o.trace(), trace);
            rules.add(new RuleEvidence(o.ruleId().toString(), o.status(), trace, o.matched(), o.missingFacts(),
                    o.locators()));
            bundle.ifPresent(b -> o.locators().forEach(locator -> {
                String body = b.bodies().get(locator);
                if (body != null) {
                    evidence.put(locator, body);
                }
            }));
        }
        return new ExplanationInput(result.scanId(), rules, evidence);
    }

    /** One line per node, depth first: path, operator and value. The facts a node read are left out. */
    private static void trace(TraceNode node, List<String> out) {
        out.add(node.path() + ":" + node.op() + ":" + node.value().name());
        node.children().forEach(child -> trace(child, out));
    }
}
