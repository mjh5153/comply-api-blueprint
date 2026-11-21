package io.github.mjh5153.comply.trace;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Implements({"DEC-TRACE", "PROC-02"})
public final class RegisterRules {
    private static final Pattern ID = Pattern.compile("^[A-Z]+(-[A-Z0-9]+)+$");

    private RegisterRules() {
    }

    public static List<String> check(SpecRegister register, String sourceText, String actualSourceSha256) {
        List<String> errors = new ArrayList<>();
        if (!actualSourceSha256.equals(register.recordedSourceHash())) {
            errors.add("rule 1: source hash " + actualSourceSha256 + " differs from recorded "
                    + register.recordedSourceHash());
        }
        String normalizedSource = normalize(sourceText);
        Set<String> seen = new HashSet<>();
        Map<String, String> flat = new HashMap<>();
        for (String line : register.malformedLines()) {
            errors.add("rule 2: malformed register line: " + line);
        }
        for (RequirementRow row : register.rows()) {
            if (!row.isSessionDecision() && !normalizedSource.contains(normalize(row.quote()))) {
                errors.add("rule 1: " + row.id() + " quote not found in pinned source");
            }
            if (!ID.matcher(row.id()).matches()) {
                errors.add("rule 2: malformed id " + row.id());
            }
            if (!seen.add(row.id())) {
                errors.add("rule 2: duplicate id " + row.id());
            } else {
                String previous = flat.putIfAbsent(row.flatId(), row.id());
                if (previous != null) {
                    errors.add("rule 2: " + row.id() + " collides with " + previous + " after hyphen removal");
                }
            }
            if (row.specSections().isBlank()) {
                errors.add("rule 3: " + row.id() + " has no spec section");
            }
            if (row.isDeferredOrRejected() && !row.status().matches("^(DEFERRED|REJECTED)\\(.+\\)$")) {
                errors.add("rule 3: " + row.id() + " DEFERRED/REJECTED without reason");
            }
            if (Phase.NONE.equals(row.phase()) || Phase.NONE.equals(row.verification())) {
                if (!row.isDeferredOrRejected()) {
                    errors.add("rule 3: " + row.id() + " has no phase or verification but is not DEFERRED/REJECTED");
                }
            } else {
                try {
                    Phase.rank(row.phase());
                } catch (IllegalArgumentException e) {
                    errors.add("rule 2: " + row.id() + " has invalid phase " + row.phase());
                }
            }
        }
        return errors;
    }

    static String normalize(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }
}
