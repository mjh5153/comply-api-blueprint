package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ScenarioFilesTest {

    @Test
    @Tag("PERF-04")
    void PERF04_everyScenarioFileLoadsWithTheSpecValues() {
        for (String name : List.of("smoke", "load-warm-1x", "load-warm-2x", "load-warm-10x", "load-cold-1x",
                "stress-ramp", "fault-mix", "big-artifact")) {
            assertThat(Scenario.load(name).name()).isEqualTo(name);
        }
        for (String name : List.of("load-warm-1x", "load-cold-1x", "big-artifact")) {
            assertThat(Scenario.load(name).capSeconds()).as(name).isEqualTo(900);
        }
        for (String name : List.of("load-warm-2x", "load-warm-10x", "stress-ramp", "fault-mix")) {
            assertThat(Scenario.load(name).capSeconds()).as(name).isEqualTo(2700);
        }
        assertThat(Scenario.load("load-warm-1x").targets()).isEqualTo(new Scenario.Targets(600, 768));
        assertThat(Scenario.load("load-cold-1x").cold()).isTrue();
        assertThat(Scenario.load("stress-ramp").ramp()).containsExactly(50, 100, 200, 400, 800);
        assertThat(Scenario.load("fault-mix").faults())
                .isEqualTo(new Scenario.Faults(0.10, 0.05, 0.05, 0.02, 1));
        assertThat(Scenario.load("big-artifact").bigArtifactMiB()).isEqualTo(45);
        assertThat(Scenario.load("big-artifact").oversizeArtifactMiB()).isEqualTo(60);
        assertThat(Scenario.load("load-warm-10x").sources()).isEqualTo(500);
        assertThat(Scenario.load("load-warm-10x").targets()).isEqualTo(Scenario.Targets.NONE);
    }
}
