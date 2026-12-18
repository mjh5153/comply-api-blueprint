package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

class CrawlerPerfSmokeIT {

    @Test
    @Tag("PERF-03")
    @Tag("PERF-07")
    void PERF03_PERF07_smokeRunCrawlsOnlySyntheticHostsPolitelyAndMeasuresTheRun(
            @TempDir(cleanup = CleanupMode.ON_SUCCESS) Path work)
            throws Exception {
        try {
            smoke(work);
        } catch (AssertionError | Exception e) {
            // ci.yml uploads no artifacts, so a red required check must explain itself.
            throw new AssertionError(e + "\n--- child log tail (" + work + ") ---\n" + childLogTail(work), e);
        }
    }

    private static void smoke(Path work) throws Exception {
        try (Orchestrator orchestrator = Orchestrator.start(work, ChildLauncher.process(work), "process")) {
            RunResult result = orchestrator.run(Scenario.load("smoke"));
            System.out.println("smoke run: " + result);

            assertThat(result.child().exitCode()).as("child exit status; logs kept in %s", work).isZero();
            assertThat(result.politenessViolations()).as("politeness; breaches %s", result.breaches()).isZero();
            assertThat(result.breaches()).isEmpty();
            assertThat(result.child().fetchP95Ms()).as("the meter registry recorded fetches").isPositive();
            assertThat(result.child().sleptSeconds()).as("real politeness waits happened").isPositive();
            assertThat(result.unchangedRatioPct()).isBetween(1.0, 99.0);
            assertThat(orchestrator.lastJournal()).isNotEmpty()
                    .allSatisfy(r -> assertThat(r.host()).endsWith(".perf.invalid"));
        }
    }

    static String childLogTail(Path work) {
        StringBuilder out = new StringBuilder();
        try (java.util.stream.Stream<Path> files = java.nio.file.Files.list(work)) {
            for (Path log : files.filter(f -> f.getFileName().toString().matches("child-.*\\.log")).sorted().toList()) {
                java.util.List<String> lines = java.nio.file.Files.readAllLines(log);
                out.append("== ").append(log.getFileName()).append(" ==\n");
                out.append(String.join("\n", lines.subList(Math.max(0, lines.size() - 80), lines.size())))
                        .append('\n');
            }
        } catch (java.io.IOException | RuntimeException e) {
            out.append("(could not read child logs: ").append(e).append(")\n");
        }
        return out.toString();
    }
}
