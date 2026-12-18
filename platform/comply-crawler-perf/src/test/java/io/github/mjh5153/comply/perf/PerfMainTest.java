package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PerfMainTest {

    private static RunResult result(String scenario, List<String> breaches) {
        ChildResult child = new ChildResult(0, 42.5, 1, 2, 3, 1, 4, 100, 512.0, 1, 1, 0, 0);
        return new RunResult(scenario, 5, "process", child, false, false, 0, 0, 1, 50, Map.of(), breaches);
    }

    @Test
    @Tag("PERF-06")
    void PERF06_flagsSelectScenariosModeSizeAndOutput() {
        PerfMain.Options weekly = PerfMain.Options.parse("--weekly", "--mode", "container", "--out", "r.json");
        assertThat(weekly.scenarios()).containsExactly("load-warm-1x", "load-warm-2x", "load-warm-10x",
                "load-cold-1x", "fault-mix", "big-artifact");
        assertThat(weekly.mode()).isEqualTo("container");
        assertThat(weekly.out()).isEqualTo(Path.of("r.json"));

        PerfMain.Options named = PerfMain.Options.parse("--scenario", "smoke,fault-mix", "--sources", "7");
        assertThat(named.scenarios()).containsExactly("smoke", "fault-mix");
        assertThat(named.mode()).isEqualTo("process");
        assertThat(named.sources()).isEqualTo(7);

        assertThatThrownBy(() -> PerfMain.Options.parse("--scenario", "smoke", "--weekly"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfMain.Options.parse("--mode", "process"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfMain.Options.parse("--scenario", "smoke", "--mode", "vm"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfMain.Options.parse("--scenario", "smoke", "--bogus"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("PERF-06")
    void PERF06_exitIsZeroOnlyWhenNoRunBreachesAndTwoOnAHarnessError() {
        assertThat(PerfMain.exitCode(List.of(result("smoke", List.of())))).isZero();
        assertThat(PerfMain.exitCode(List.of(result("smoke", List.of()), result("x", List.of("out of memory")))))
                .isEqualTo(1);

        PrintStream originalErr = System.err;
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        try {
            assertThat(PerfMain.execute(new String[] {"--scenario", "no-such-scenario"}, Map.of())).isEqualTo(2);
            assertThat(PerfMain.execute(new String[] {"--nonsense"}, Map.of())).isEqualTo(2);
        } finally {
            System.setErr(originalErr);
        }
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("no-such-scenario").contains("--nonsense");
    }

    @Test
    @Tag("PERF-05")
    void PERF05_onlyReportScenariosReachBencherAndTheStepSummaryGetsATable(@TempDir Path dir) throws Exception {
        RunResult smoke = result("smoke", List.of());
        RunResult reported = result("load-warm-1x", List.of("run-duration 700 s > 600 s"));
        Path out = dir.resolve("bencher.json");
        Path summary = dir.resolve("summary.md");
        Files.writeString(summary, "earlier step\n");

        PerfMain.publish(List.of(smoke, reported), Map.of("smoke", false, "load-warm-1x", true), out,
                Map.of("GITHUB_STEP_SUMMARY", summary.toString()));

        assertThat(new ObjectMapper().readTree(Files.readString(out)).fieldNames())
                .toIterable().containsExactly("load-warm-1x");
        assertThat(Files.readString(summary)).startsWith("earlier step\n")
                .contains("| Scenario | Sources | Run seconds | RSS MiB | Violations | Breaches |")
                .contains("| smoke | 5 | 42.5 | 512 | 0 | none |")
                .contains("| load-warm-1x | 5 | 42.5 | 512 | 0 | run-duration 700 s > 600 s |");
    }

    @Test
    @Tag("PERF-05")
    void PERF05_resultsAreWrittenAfterEachScenarioSoAKilledJobKeepsFinishedOnes(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("results.json");
        List<String> seenBeforeEachRun = new java.util.ArrayList<>();
        PerfMain.RunnerFactory factory = options -> new PerfMain.Runner() {
            @Override
            public List<RunResult> run(Scenario scenario) throws Exception {
                seenBeforeEachRun.add(Files.exists(out)
                        ? String.join(",", iterable(new ObjectMapper().readTree(Files.readString(out)).fieldNames()))
                        : "none");
                if (scenario.name().equals("fault-mix")) {
                    throw new IllegalStateException("job killed here");
                }
                return List.of(result(scenario.name(), List.of()));
            }

            @Override
            public void close() {
            }
        };

        int exit = quietly(() -> PerfMain.execute(
                new String[] {"--scenario", "load-warm-1x,fault-mix", "--out", out.toString()}, Map.of(), factory));

        assertThat(exit).isEqualTo(2);
        assertThat(seenBeforeEachRun).containsExactly("none", "load-warm-1x");
        assertThat(new ObjectMapper().readTree(Files.readString(out)).fieldNames())
                .toIterable().containsExactly("load-warm-1x");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_aHarnessErrorExitsTwoAndPrintsTheThrowable() {
        PerfMain.RunnerFactory factory = options -> {
            throw new AssertionError("harness exploded");
        };
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        int exit;
        try {
            exit = PerfMain.execute(new String[] {"--scenario", "smoke"}, Map.of(), factory);
        } finally {
            System.setErr(originalErr);
        }
        assertThat(exit).isEqualTo(2);
        assertThat(err.toString(StandardCharsets.UTF_8)).contains("java.lang.AssertionError: harness exploded");
    }

    private static Iterable<String> iterable(java.util.Iterator<String> it) {
        return () -> it;
    }

    private static int quietly(java.util.function.IntSupplier call) {
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
        try {
            return call.getAsInt();
        } finally {
            System.setErr(originalErr);
        }
    }
}
