package io.github.mjh5153.comply.runtime.worker.load;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Reads the committed local load report (docs/superpowers/evidence/P5a-load.md) in every build and checks the
 * envelope against it. The harness that writes the report is LoadHarness; it is run by hand for the gate.
 */
@Implements({"TEST-10", "NFR-02", "NFR-03", "NFR-09", "REL-13", "DEC-LOAD-HARNESS"})
class LoadReportTest {
    static final Path REPORT = repoRoot().resolve("docs/superpowers/evidence/P5a-load.md");

    private static Path repoRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("docs/superpowers"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("repository root not found");
        }
        return dir;
    }

    static LoadReport report() throws IOException {
        return LoadReport.parse(Files.readString(REPORT));
    }

    @Test
    @Tag("TEST-10")
    void TEST10_percentilesAreNearestRank() {
        List<Long> sample = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            sample.add(i * 100);
        }
        Collections.shuffle(sample, new Random(7));
        assertThat(LoadStats.percentile(sample, 0.50)).isEqualTo(1000);
        assertThat(LoadStats.percentile(sample, 0.95)).isEqualTo(1900);
        assertThat(LoadStats.percentile(List.of(42L), 0.95)).isEqualTo(42);
        assertThatThrownBy(() -> LoadStats.percentile(List.of(), 0.5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("TEST-10")
    void TEST10_aReportSurvivesRenderingAndParsing() {
        LoadReport written = new LoadReport("machine", 8, "17.0.12",
                List.of(new LoadReport.Cell(25, "large", 24, 1200, 2900, 0, 3, 410)),
                new LoadReport.Cached(200, 35));
        assertThat(LoadReport.parse(written.render())).isEqualTo(written);
    }

    @Test
    @Tag("DEC-LOAD-HARNESS")
    @Tag("TEST-10")
    void DECLOADHARNESS_TEST10_reportCoversTheWholeMatrix() throws IOException {
        LoadReport report = report();
        Set<String> cells = new TreeSet<>();
        for (LoadReport.Cell cell : report.cells()) {
            cells.add(cell.concurrency() + "/" + cell.size());
            assertThat(cell.scans()).as(cell.concurrency() + "/" + cell.size()).isGreaterThanOrEqualTo(20);
        }
        assertThat(cells).containsExactlyInAnyOrder("1/small", "1/normal", "1/large", "10/small", "10/normal",
                "10/large", "25/small", "25/normal", "25/large");
        assertThat(report.cached().gets()).isEqualTo(200);
    }

    @Test
    @Tag("NFR-02")
    void NFR02_scanLatencyIsBelowTenSecondsMedianAndThirtySecondsP95AtEveryCell() throws IOException {
        assertThat(report().cells()).isNotEmpty().allSatisfy(cell -> {
            assertThat(cell.p50Ms()).as("p50 " + cell.concurrency() + "/" + cell.size()).isLessThan(10_000);
            assertThat(cell.p95Ms()).as("p95 " + cell.concurrency() + "/" + cell.size()).isLessThan(30_000);
        });
    }

    @Test
    @Tag("NFR-03")
    void NFR03_cachedResultRetrievalIsBelowOneSecondP95() throws IOException {
        assertThat(report().cached().p95Ms()).isLessThan(1_000);
    }

    @Test
    @Tag("NFR-09")
    void NFR09_twentyFiveConcurrentScansCompleteWithNoErrorBeyondDesignedRefusals() throws IOException {
        List<LoadReport.Cell> at25 = report().cells().stream().filter(c -> c.concurrency() == 25).toList();
        assertThat(at25).hasSize(3).allSatisfy(cell -> assertThat(cell.errors()).as(cell.size()).isZero());
        assertThat(report().cells()).allSatisfy(cell -> assertThat(cell.errors()).isZero());
    }

    @Test
    @Tag("REL-13")
    void REL13_theReportSaysItIsALocalMeasurementAndNotAGuarantee() throws IOException {
        String text = Files.readString(REPORT);
        assertThat(text).contains(LoadReport.HEADER)
                .contains("CPUs:").contains("JDK:").contains("Machine:")
                .doesNotContainIgnoringCase("guarantee");
    }
}
