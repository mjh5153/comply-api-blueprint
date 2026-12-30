package io.github.mjh5153.comply.trace;

import io.github.mjh5153.comply.Implements;
import java.util.List;

@Implements({"DEC-P4-SPLIT", "DEC-P5-SPLIT", "DEC-RGW-ORDER", "DEC-PERF-ORDER", "DEC-RKG-ORDER"})
public final class Phase {
    /** Used by DEFERRED/REJECTED rows that belong to no phase (spec Appendix A). */
    public static final String NONE = "—";
    /**
     * Delivery order; P1+ ranks as P1, Phase 2 is split into P2a then P2b (DEC-P2-SPLIT), Phase 3 into P3a then P3b
     * (DEC-P3-SPLIT), Phase 4 into P4a then P4b (DEC-P4-SPLIT).
     * P5 is split into P5a (local evidence) and P5b (deployed stack) by DEC-P5-SPLIT.
     * RGW-1..RGW-6 (DEC-RGW-ORDER) rank after P5a and before P5b.
     * PERF-1 (DEC-PERF-ORDER) ranks after P5b: crawler performance testing.
     * RKG-0 (DEC-RKG-ORDER) ranks after PERF-1: ruleset carry-forward. RKG-1 follows RKG-0: the catalog diff.
     */
    private static final List<String> ORDER = List.of("P0", "P1", "P2a", "P2b", "P3a", "P3b", "P4a", "P4b", "P5a",
            "RGW-1", "RGW-2", "RGW-3", "RGW-4", "RGW-5", "RGW-6", "P5b", "PERF-1", "RKG-0", "RKG-1");

    private Phase() {
    }

    public static int rank(String phase) {
        String p = phase.strip();
        int rank = ORDER.indexOf(p.equals("P1+") ? "P1" : p);
        if (rank < 0) {
            throw new IllegalArgumentException("invalid phase: " + phase);
        }
        return rank;
    }

    public static boolean isDue(String rowPhase, String currentPhase) {
        return !NONE.equals(rowPhase.strip()) && rank(rowPhase) <= rank(currentPhase);
    }
}
