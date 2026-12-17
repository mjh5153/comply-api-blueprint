package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TargetCheckTest {
    static final Scenario ONE_X = new Scenario("load-warm-1x", 50, 0.4, 2, 6, 0.05, false, null, null, null,
            List.of(), 900, new Scenario.Targets(600, 768), true);

    static RunResult result(double seconds, Double rss, boolean oom, boolean timedOut) {
        ChildResult child = new ChildResult(0, seconds, 1, 2, 3, 4, 5, 100, rss, 6, 7, 0, 0);
        return new RunResult("load-warm-1x", 50, "container", child, oom, timedOut, 0, 0, 0, 95, Map.of(),
                List.of());
    }

    @Test
    @Tag("PERF-06")
    void PERF06_runTimeRssOomAndTimeoutAreEachABreach() {
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false), Map.of(), Map.of())).isEmpty();
        assertThat(TargetCheck.breaches(ONE_X, result(601, 700.0, false, false), Map.of(), Map.of()))
                .containsExactly("run-duration 601 s > 600 s");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 800.0, false, false), Map.of(), Map.of()))
                .containsExactly("rss-peak 800 MiB > 768 MiB");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, true, false), Map.of(), Map.of()))
                .contains("out of memory");
        assertThat(TargetCheck.breaches(ONE_X, result(900, null, false, true), Map.of(), Map.of()))
                .contains("timed out at the 900 s cap");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_aNonZeroExitStatusIsABreach() {
        RunResult r = result(500, 700.0, false, false);
        RunResult failed = new RunResult(r.scenario(), r.sources(), r.mode(), r.child().withExitCode(3), false,
                false, 0, 0, 0, 95, Map.of(), List.of());
        assertThat(TargetCheck.breaches(ONE_X, failed, Map.of(), Map.of())).containsExactly("exit status 3");
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aFirstGapShortfallIsTrackedButNeverABreach() {
        RunResult r = result(500, 700.0, false, false);
        RunResult shortFirstGap = new RunResult(r.scenario(), r.sources(), r.mode(), r.child(), false, false, 0,
                9_000, 0, 95, Map.of(), List.of());
        assertThat(TargetCheck.breaches(ONE_X, shortFirstGap, Map.of(), Map.of())).isEmpty();
    }

    @Test
    @Tag("PERF-04")
    void PERF04_faultedSourcesMustFailWithTheirClassAndHealthySourcesMustNot() {
        Map<String, Fault> faults = Map.of("slow", Fault.SLOW, "limited", Fault.RATE_LIMITED,
                "redirect", Fault.OFF_ALLOW_REDIRECT, "huge", Fault.OVERSIZE, "fine", Fault.NONE);
        Map<String, String> good = Map.of("slow", "UNCHANGED", "limited", "FAILED:TRANSIENT",
                "redirect", "FAILED:POLICY_REJECTED", "huge", "FAILED:LIMIT_EXCEEDED", "fine", "CHANGED_STORED");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false), good, faults)).isEmpty();

        Map<String, String> bad = new java.util.HashMap<>(good);
        bad.put("fine", "FAILED:TRANSIENT");
        bad.put("redirect", "UNCHANGED");
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false), bad, faults))
                .containsExactlyInAnyOrder("fine: expected success, got FAILED:TRANSIENT",
                        "redirect: expected FAILED:POLICY_REJECTED, got UNCHANGED");
    }

    @Test
    @Tag("PERF-04")
    void PERF04_serverErrorAndHangExpectTransientAndBigExpectsSuccess() {
        Map<String, Fault> faults = Map.of("err", Fault.SERVER_ERROR, "hang", Fault.HANG, "big", Fault.BIG);
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false),
                Map.of("err", "FAILED:TRANSIENT", "hang", "FAILED:TRANSIENT", "big", "CHANGED_STORED"), faults))
                .isEmpty();
        assertThat(TargetCheck.breaches(ONE_X, result(500, 700.0, false, false),
                Map.of("err", "UNCHANGED", "hang", "FAILED:UPSTREAM_ERROR", "big", "FAILED:LIMIT_EXCEEDED"), faults))
                .containsExactlyInAnyOrder("err: expected FAILED:TRANSIENT, got UNCHANGED",
                        "hang: expected FAILED:TRANSIENT, got FAILED:UPSTREAM_ERROR",
                        "big: expected success, got FAILED:LIMIT_EXCEEDED");
    }
}
