package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The persisted result of one scan: the per-rule outcomes and a content hash over them. evaluatedAt is left out of
 * the hash so a rerun over the same pinned inputs reproduces it (AC-11, NFR-06).
 */
@Implements({"SCAN-05", "SCAN-19", "AC-11", "NFR-06"})
public record ScanResult(TenantId tenantId, UUID scanId, List<RuleOutcome> outcomes, ContentHash contentHash,
                         ContentHash evidenceBundleHash, String engineVersion, Instant evaluatedAt) {
    public ScanResult {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(evidenceBundleHash, "evidenceBundleHash");
        Objects.requireNonNull(engineVersion, "engineVersion");
        Objects.requireNonNull(evaluatedAt, "evaluatedAt");
        outcomes = List.copyOf(outcomes);
        evaluatedAt = evaluatedAt.truncatedTo(ChronoUnit.MICROS);
    }

    public Map<ApplicabilityStatus, Integer> counts() {
        Map<ApplicabilityStatus, Integer> counts = new EnumMap<>(ApplicabilityStatus.class);
        for (ApplicabilityStatus status : ApplicabilityStatus.values()) {
            counts.put(status, 0);
        }
        for (RuleOutcome outcome : outcomes) {
            counts.merge(outcome.status(), 1, Integer::sum);
        }
        return counts;
    }

    public static ContentHash contentHashOf(List<RuleOutcome> outcomes) {
        StringBuilder text = new StringBuilder("scan-result/1\n");
        outcomes.stream().sorted(Comparator.comparing(RuleOutcome::ruleId)).forEach(o -> {
            text.append(o.ruleId()).append('|')
                    .append(o.predicateHash().value()).append('|')
                    .append(o.status().name()).append('|')
                    .append(o.value().name()).append('|')
                    .append(o.reviewStatus().name()).append('|')
                    .append(String.join(",", o.matched())).append('|')
                    .append(String.join(",", o.unmatched())).append('|')
                    .append(String.join(",", o.factsUsed())).append('|')
                    .append(String.join(",", o.missingFacts())).append('|')
                    .append(String.join(",", o.locators())).append('|')
                    .append(o.engineVersion()).append('|');
            trace(text, o.trace());
            text.append('\n');
        });
        return ContentHash.of(text.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void trace(StringBuilder text, TraceNode node) {
        text.append(node.path()).append(':').append(node.op()).append(':').append(node.value().name())
                .append('[').append(String.join(",", node.factsRead())).append(']').append('(');
        boolean first = true;
        for (TraceNode child : node.children()) {
            if (!first) {
                text.append(';');
            }
            first = false;
            trace(text, child);
        }
        text.append(')');
    }

    /** Ids, counts and hashes only (OBS-03). */
    @Override
    public String toString() {
        return "ScanResult[scanId=" + scanId + ", rules=" + outcomes.size() + "]";
    }
}
