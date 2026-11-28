package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** The umbrella section 6.3 state machine, mirrored by the V9 trigger (SCAN-15, SCAN-17; decisions 11, 17, 21). */
@Implements({"SCAN-15", "SCAN-17"})
public enum ScanState {
    ACCEPTED, QUEUED, EVALUATING, RETRIEVING_EVIDENCE, EXPLAINING, PERSISTING, COMPLETED,
    CANCEL_REQUESTED, CANCELLED, FAILED_RETRYABLE, FAILED_PERMANENT, EXPIRED;

    private static final Map<ScanState, Set<ScanState>> FORWARD = forward();

    private static Map<ScanState, Set<ScanState>> forward() {
        Map<ScanState, Set<ScanState>> m = new EnumMap<>(ScanState.class);
        m.put(ACCEPTED, EnumSet.of(QUEUED, EXPIRED));
        m.put(QUEUED, EnumSet.of(EVALUATING, EXPIRED));
        m.put(EVALUATING, EnumSet.of(RETRIEVING_EVIDENCE));
        m.put(RETRIEVING_EVIDENCE, EnumSet.of(EXPLAINING, PERSISTING));
        m.put(EXPLAINING, EnumSet.of(PERSISTING));
        m.put(PERSISTING, EnumSet.of(COMPLETED));
        m.put(CANCEL_REQUESTED, EnumSet.of(CANCELLED));
        m.put(FAILED_RETRYABLE, EnumSet.of(EXPIRED));
        return m;
    }

    public boolean terminal() {
        return this == COMPLETED || this == CANCELLED || this == FAILED_PERMANENT || this == EXPIRED;
    }

    public boolean working() {
        return this == EVALUATING || this == RETRIEVING_EVIDENCE || this == EXPLAINING || this == PERSISTING;
    }

    /** Counts toward admission (Global Constraints): every non-terminal state. */
    public boolean active() {
        return !terminal();
    }

    public static boolean allowed(ScanState from, ScanState to, ScanState resume) {
        if (from.terminal()) {
            return false;
        }
        if (from == to) {
            return from.working();
        }
        if (FORWARD.getOrDefault(from, Set.of()).contains(to)) {
            return true;
        }
        if (from != CANCEL_REQUESTED && (to == FAILED_RETRYABLE || to == FAILED_PERMANENT || to == CANCEL_REQUESTED)) {
            return true;
        }
        return from == FAILED_RETRYABLE && to == resume;
    }
}
