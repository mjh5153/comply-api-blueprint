package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/** The whole model input: the stored result per rule and the cited clause text. Nothing else (AGT-19). */
@Implements({"AGT-19"})
public record ExplanationInput(UUID scanId, List<RuleEvidence> rules, Map<String, String> evidenceByLocator) {
    public ExplanationInput {
        Objects.requireNonNull(scanId, "scanId");
        rules = List.copyOf(rules);
        TreeMap<String, String> sorted = new TreeMap<>();
        evidenceByLocator.forEach((locator, text) ->
                sorted.put(Objects.requireNonNull(locator, "locator"), Objects.requireNonNull(text, "evidence text")));
        evidenceByLocator = Collections.unmodifiableMap(sorted);
    }

    /** Ids and counts only (OBS-03). */
    @Override
    public String toString() {
        return "ExplanationInput[scanId=" + scanId + ", rules=" + rules.size() + ", evidence="
                + evidenceByLocator.size() + "]";
    }
}
