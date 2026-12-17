package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class RampTest {

    @Test
    @Tag("PERF-06")
    void PERF06_theRampStopsAtTheFirstBrokenLimitAndReportsIt() {
        Scenario ramp = Scenario.load("stress-ramp");
        List<Integer> asked = new ArrayList<>();
        List<RunResult> results = Ramp.run(ramp, s -> {
            asked.add(s.sources());
            List<String> breaches = s.sources() >= 200 ? List.of("timed out at the 2700 s cap") : List.of();
            ChildResult child = new ChildResult(0, 1, 1, 1, 1, 1, 1, 1, 1.0, 1, 1, 0, 0);
            return new RunResult("stress-ramp", s.sources(), "container", child, false, !breaches.isEmpty(), 0, 0, 0, 0,
                    Map.of(), breaches);
        });
        assertThat(asked).containsExactly(50, 100, 200);
        assertThat(results).last().satisfies(r -> assertThat(r.breaches()).containsExactly("timed out at the 2700 s cap"));
    }
}
