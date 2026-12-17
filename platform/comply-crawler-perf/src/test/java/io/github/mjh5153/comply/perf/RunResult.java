package io.github.mjh5153.comply.perf;

import java.util.List;
import java.util.Map;

/** One scenario run: what the child measured plus what the harness observed around it. */
public record RunResult(String scenario, int sources, String mode, ChildResult child, boolean oom, boolean timedOut,
        int politenessViolations, double firstGapShortfallMaxMs, double originServeP95Ms, double unchangedRatioPct,
        Map<String, Integer> failuresByClass, List<String> breaches) {

    public RunResult withBreaches(List<String> newBreaches) {
        return new RunResult(scenario, sources, mode, child, oom, timedOut, politenessViolations,
                firstGapShortfallMaxMs, originServeP95Ms, unchangedRatioPct, failuresByClass, newBreaches);
    }
}
