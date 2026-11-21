package io.github.mjh5153.comply.trace;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Phase {
    /** Used by DEFERRED/REJECTED rows that belong to no phase (spec Appendix A). */
    public static final String NONE = "—";
    private static final Pattern PHASE = Pattern.compile("^P([0-5])\\+?$");

    private Phase() {
    }

    public static int rank(String phase) {
        Matcher m = PHASE.matcher(phase.strip());
        if (!m.matches()) {
            throw new IllegalArgumentException("invalid phase: " + phase);
        }
        return Integer.parseInt(m.group(1));
    }

    public static boolean isDue(String rowPhase, String currentPhase) {
        return !NONE.equals(rowPhase.strip()) && rank(rowPhase) <= rank(currentPhase);
    }
}
