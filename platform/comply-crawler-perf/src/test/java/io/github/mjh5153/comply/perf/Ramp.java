package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** The stress ramp: the scenario at each size in turn, stopping after the first run that breaks a limit. */
@Implements({"PERF-06"})
public final class Ramp {
    private Ramp() {
    }

    public static List<RunResult> run(Scenario s, Function<Scenario, RunResult> runner) {
        List<RunResult> results = new ArrayList<>();
        for (int size : s.ramp()) {
            RunResult result = runner.apply(s.withSources(size));
            results.add(result);
            if (!result.breaches().isEmpty()) {
                break;
            }
        }
        return results;
    }
}
