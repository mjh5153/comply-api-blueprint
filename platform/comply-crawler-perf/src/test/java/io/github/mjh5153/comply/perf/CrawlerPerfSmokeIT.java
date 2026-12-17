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
}
