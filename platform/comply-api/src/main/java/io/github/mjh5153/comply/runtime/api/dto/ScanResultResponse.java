package io.github.mjh5153.comply.runtime.api.dto;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A stored scan result: six counts and every rule's outcome with its trace (SCAN-05, SCAN-19). */
@Implements({"SCAN-05", "SCAN-19"})
public record ScanResultResponse(UUID scanId, Counts counts, String contentHash, String evidenceBundleHash,
                                 String engineVersion, Instant evaluatedAt, List<Rule> results) {
    public static ScanResultResponse of(ScanResult result) {
        Map<ApplicabilityStatus, Integer> c = result.counts();
        Counts counts = new Counts(c.get(ApplicabilityStatus.APPLICABLE), c.get(ApplicabilityStatus.NOT_APPLICABLE),
                c.get(ApplicabilityStatus.EXEMPT), c.get(ApplicabilityStatus.OUT_OF_SCOPE),
                c.get(ApplicabilityStatus.REQUIRES_MORE_INFORMATION),
                c.get(ApplicabilityStatus.POTENTIALLY_APPLICABLE));
        return new ScanResultResponse(result.scanId(), counts, result.contentHash().value(),
                result.evidenceBundleHash().value(), result.engineVersion(), result.evaluatedAt(),
                result.outcomes().stream().map(Rule::of).toList());
    }

    public record Counts(int applicable, int notApplicable, int exempt, int outOfScope, int requiresMoreInformation,
                         int potentiallyApplicable) {
    }

    public record Rule(UUID ruleId, String predicateHash, String result, String value, String reviewStatus,
                       List<String> matched, List<String> unmatched, List<String> factsUsed,
                       List<String> missingFacts, List<String> locators, Map<String, Object> trace,
                       Instant evaluatedAt, String engineVersion) {
        static Rule of(RuleOutcome o) {
            return new Rule(o.ruleId(), o.predicateHash().value(), o.status().name(), o.value().name(),
                    o.reviewStatus().name(), o.matched(), o.unmatched(), o.factsUsed(), o.missingFacts(),
                    o.locators(), trace(o.trace()), o.evaluatedAt(), o.engineVersion());
        }

        private static Map<String, Object> trace(TraceNode node) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("path", node.path());
            json.put("op", node.op());
            json.put("value", node.value().name());
            json.put("factsRead", node.factsRead());
            json.put("children", node.children().stream().map(Rule::trace).toList());
            return json;
        }
    }
}
