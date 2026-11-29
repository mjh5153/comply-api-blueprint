package io.github.mjh5153.comply.explanation.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;

/** One rule's plain-language summary and the locators it cites (explanation/1). */
@Implements({"AGT-20", "SCAN-22"})
public record ExplanationItem(String ruleId, String summary, List<String> citedLocators) {
    public static final int MAX_SUMMARY_CHARS = 600;
    public static final int MAX_CITED_LOCATORS = 20;

    public ExplanationItem {
        Objects.requireNonNull(ruleId, "ruleId");
        Objects.requireNonNull(summary, "summary");
        if (summary.isEmpty() || summary.length() > MAX_SUMMARY_CHARS) {
            throw new IllegalArgumentException("summary must be 1.." + MAX_SUMMARY_CHARS + " characters");
        }
        citedLocators = List.copyOf(citedLocators);
        if (citedLocators.size() > MAX_CITED_LOCATORS) {
            throw new IllegalArgumentException("at most " + MAX_CITED_LOCATORS + " cited locators");
        }
    }

    /** Never prints the model's text (OBS-03). */
    @Override
    public String toString() {
        return "ExplanationItem[ruleId=" + ruleId + ", citedLocators=" + citedLocators.size() + "]";
    }
}
