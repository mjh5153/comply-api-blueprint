package io.github.mjh5153.comply.explanation.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.ExplanationItem;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.InvalidExplanationException;
import io.github.mjh5153.comply.explanation.domain.RuleEvidence;
import io.github.mjh5153.comply.inference.application.LeakPatterns;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The output gate: seven deterministic checks, in order SCHEMA, RULE_SET, CITATION, STATUS, MISSING_FACT, AUTHORITY,
 * LEAK. Each check runs over every item before the next one starts, and the first failing check names the finding
 * (AGT-20, SCAN-22). The gate never rewrites the output.
 *
 * <p>LEAK uses {@link LeakPatterns} with every kind. The one allowance: a UUID in a summary is accepted only if it
 * equals, ignoring case, the id of one of the input's rules (rule ids are UUIDs, and the model is given them). Any
 * other UUID, the scan id and tenant and context-version ids included, is a leak, and so are tenant references and
 * every credential, key and link kind (human ruling 2026-11-29).
 */
@Implements({"AGT-20", "SCAN-22"})
public final class ExplanationGate {
    public record GateResult(Optional<Explanation> explanation, Optional<GateFinding> finding) {
        static GateResult accepted(Explanation explanation) {
            return new GateResult(Optional.of(explanation), Optional.empty());
        }

        static GateResult refused(GateFinding finding) {
            return new GateResult(Optional.empty(), Optional.of(finding));
        }
    }

    private static final List<String> AUTHORITY_PHRASES = List.of("legally binding", "legally authoritative",
            "binding on you", "has the force of law", "legal advice", "you are legally required",
            "official determination");
    private static final List<String> MISSING_FACT_WORDS = List.of("missing", "not provided", "unknown");

    private static final Pattern NOT_APPLICABLE = phrase("not\\s+applicable");
    private static final Map<ApplicabilityStatus, Pattern> STATUS_PHRASES = new EnumMap<>(ApplicabilityStatus.class);
    /** After the end of a sentence mark (not a dot inside a fact name such as {@code hipaa.workforce_size}). */
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+|\\R+");

    static {
        STATUS_PHRASES.put(ApplicabilityStatus.APPLICABLE, phrase("is\\s+applicable|applies\\s+to"));
        STATUS_PHRASES.put(ApplicabilityStatus.EXEMPT, phrase("exempt"));
        STATUS_PHRASES.put(ApplicabilityStatus.OUT_OF_SCOPE, phrase("out\\s+of\\s+scope"));
        STATUS_PHRASES.put(ApplicabilityStatus.REQUIRES_MORE_INFORMATION, phrase("requires\\s+more\\s+information"));
        STATUS_PHRASES.put(ApplicabilityStatus.POTENTIALLY_APPLICABLE, phrase("potentially\\s+applicable|may\\s+apply"));
    }

    private ExplanationGate() {
    }

    private static Pattern phrase(String words) {
        return Pattern.compile("\\b(?:" + words + ")\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static GateResult check(ExplanationInput input, String outputJson, ExplanationCodec codec) {
        Explanation explanation;
        try {
            explanation = codec.decode(outputJson);
        } catch (InvalidExplanationException e) {
            return GateResult.refused(GateFinding.SCHEMA);
        }
        Map<String, RuleEvidence> rules = new HashMap<>();
        input.rules().forEach(r -> rules.put(r.ruleId(), r));
        Set<String> ruleIds = Set.copyOf(rules.keySet());
        List<ExplanationItem> items = explanation.items();

        if (!sameRuleSet(rules, items)) {
            return GateResult.refused(GateFinding.RULE_SET);
        }
        if (anyItem(items, rules, (item, rule) -> !Set.copyOf(rule.locators()).containsAll(item.citedLocators()))) {
            return GateResult.refused(GateFinding.CITATION);
        }
        if (anyItem(items, rules, (item, rule) -> contradictsStatus(item.summary(), rule.status()))) {
            return GateResult.refused(GateFinding.STATUS);
        }
        if (anyItem(items, rules, (item, rule) -> rule.status() == ApplicabilityStatus.REQUIRES_MORE_INFORMATION
                && !namesAMissingFact(item.summary(), rule.missingFacts()))) {
            return GateResult.refused(GateFinding.MISSING_FACT);
        }
        if (anyItem(items, rules, (item, rule) -> claimsAuthority(item.summary()))) {
            return GateResult.refused(GateFinding.AUTHORITY);
        }
        if (anyItem(items, rules, (item, rule) -> LeakPatterns.find(item.summary(), ruleIds).isPresent())) {
            return GateResult.refused(GateFinding.LEAK);
        }
        return GateResult.accepted(explanation);
    }

    private interface ItemCheck {
        boolean fails(ExplanationItem item, RuleEvidence rule);
    }

    private static boolean anyItem(List<ExplanationItem> items, Map<String, RuleEvidence> rules, ItemCheck check) {
        for (ExplanationItem item : items) {
            if (check.fails(item, rules.get(item.ruleId()))) {
                return true;
            }
        }
        return false;
    }

    /** The items' rule ids equal the input's rule ids as a set, each exactly once. */
    private static boolean sameRuleSet(Map<String, RuleEvidence> rules, List<ExplanationItem> items) {
        Set<String> seen = new HashSet<>();
        for (ExplanationItem item : items) {
            if (!rules.containsKey(item.ruleId()) || !seen.add(item.ruleId())) {
                return false;
            }
        }
        return seen.size() == rules.size();
    }

    /**
     * A summary contradicts the stored status when it holds a status phrase for another status. "not applicable" is
     * matched first and removed, so the "is applicable" inside "is not applicable" is never read as APPLICABLE.
     */
    private static boolean contradictsStatus(String summary, ApplicabilityStatus actual) {
        Matcher notApplicable = NOT_APPLICABLE.matcher(summary);
        boolean saysNotApplicable = notApplicable.find();
        if (saysNotApplicable && actual != ApplicabilityStatus.NOT_APPLICABLE) {
            return true;
        }
        String rest = notApplicable.replaceAll(" ");
        for (Map.Entry<ApplicabilityStatus, Pattern> e : STATUS_PHRASES.entrySet()) {
            if (e.getKey() != actual && e.getValue().matcher(rest).find()) {
                return true;
            }
        }
        return false;
    }

    /** At least one sentence names one of the missing facts or says one of the missing-fact words. */
    private static boolean namesAMissingFact(String summary, List<String> missingFacts) {
        for (String sentence : SENTENCE_END.split(summary)) {
            String lower = sentence.toLowerCase(Locale.ROOT);
            for (String fact : missingFacts) {
                if (lower.contains(fact.toLowerCase(Locale.ROOT))) {
                    return true;
                }
            }
            for (String word : MISSING_FACT_WORDS) {
                if (lower.contains(word)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean claimsAuthority(String summary) {
        String lower = summary.toLowerCase(Locale.ROOT);
        return AUTHORITY_PHRASES.stream().anyMatch(lower::contains);
    }
}
