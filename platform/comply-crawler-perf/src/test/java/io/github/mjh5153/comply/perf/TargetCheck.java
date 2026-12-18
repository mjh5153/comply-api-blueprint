package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Compares a run with its scenario's targets and the outcome each faulted source must reach (PERF-04, PERF-06). */
@Implements({"PERF-04"})
public final class TargetCheck {
    private TargetCheck() {
    }

    public static List<String> breaches(Scenario s, RunResult partial, Map<String, String> outcomeBySourceId,
            Map<String, Fault> faultBySourceId) {
        List<String> out = new ArrayList<>();
        ChildResult child = partial.child();
        if (partial.timedOut()) {
            out.add("timed out at the " + s.capSeconds() + " s cap");
        }
        if (partial.oom()) {
            out.add("out of memory");
        }
        Integer runSeconds = s.targets().runSeconds();
        if (runSeconds != null && child.runSeconds() > runSeconds) {
            out.add("run-duration " + Math.round(child.runSeconds()) + " s > " + runSeconds + " s");
        }
        Integer rssMiB = s.targets().rssMiB();
        if (rssMiB != null && child.rssPeakMiB() != null && child.rssPeakMiB() > rssMiB) {
            out.add("rss-peak " + Math.round(child.rssPeakMiB()) + " MiB > " + rssMiB + " MiB");
        }
        if (child.exitCode() != 0) {
            out.add("exit status " + child.exitCode());
        }
        for (Map.Entry<String, Fault> entry : faultBySourceId.entrySet()) {
            String id = entry.getKey();
            String outcome = outcomeBySourceId.get(id);
            String expected = expectedFailure(entry.getValue());
            if (expected == null) {
                if (outcome == null || outcome.startsWith("FAILED")) {
                    out.add(id + ": expected success, got " + outcome);
                }
            } else if (!expected.equals(outcome)) {
                out.add(id + ": expected " + expected + ", got " + outcome);
            }
        }
        return out;
    }

    /** Failure classes per docs/runbooks/ingestion.md; null means the source must not fail. */
    private static String expectedFailure(Fault fault) {
        return switch (fault) {
            case RATE_LIMITED, SERVER_ERROR, HANG -> "FAILED:TRANSIENT";
            case OFF_ALLOW_REDIRECT -> "FAILED:POLICY_REJECTED";
            case OVERSIZE -> "FAILED:LIMIT_EXCEEDED";
            case NONE, SLOW, BIG -> null;
        };
    }
}
