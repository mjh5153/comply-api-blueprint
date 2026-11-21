package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestReportsFreshnessTest {

    /** Built in two pieces so the repository scan does not mistake this test's text for real code. */
    private static final String ANNOTATION = "@" + "Implements({\"";

    @TempDir
    Path dir;

    private Path reportModifiedAt(String relative, Instant mtime) throws Exception {
        Path file = dir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "<testsuite/>");
        Files.setLastModifiedTime(file, FileTime.from(mtime));
        return file;
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_freshnessFilterComparesAtSecondPrecisionAndSkipsFixtures() throws Exception {
        Instant start = Instant.parse("2026-11-21T10:00:00Z");
        Path before = reportModifiedAt("m/target/surefire-reports/TEST-a.xml", start.minusSeconds(5));
        Path sameSecond = reportModifiedAt("m/target/surefire-reports/TEST-b.xml", start.plusMillis(400));
        Path after = reportModifiedAt("m/target/failsafe-reports/TEST-c.xml", start.plusSeconds(30));
        Path inFixtures = reportModifiedAt("m/fixtures/x/target/surefire-reports/TEST-d.xml", start.plusSeconds(30));
        Path wrongName = reportModifiedAt("m/target/surefire-reports/other.xml", start.plusSeconds(30));

        assertThat(TestReports.isReport(dir, before, start)).isFalse();
        assertThat(TestReports.isReport(dir, sameSecond, start.plusMillis(900))).isTrue();
        assertThat(TestReports.isReport(dir, after, start)).isTrue();
        assertThat(TestReports.isReport(dir, inFixtures, start)).isFalse();
        assertThat(TestReports.isReport(dir, wrongName, start)).isFalse();
        assertThat(TestReports.isReport(dir, before, null)).isTrue();
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_fixturesExclusionAppliesOnlyBelowTheScannedRoot() throws Exception {
        Path root = dir.resolve("fixtures/checkout/platform");
        Path report = root.resolve("m/target/surefire-reports/TEST-a.xml");
        Files.createDirectories(report.getParent());
        Files.writeString(report, "<testsuite/>");
        Path nested = root.resolve("m/src/test/resources/fixtures/t/target/surefire-reports/TEST-b.xml");
        Files.createDirectories(nested.getParent());
        Files.writeString(nested, "<testsuite/>");

        assertThat(TestReports.isReport(root, report, null)).isTrue();
        assertThat(TestReports.isReport(root, nested, null)).isFalse();
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_codeScannerFixturesExclusionAppliesOnlyBelowTheScannedRoot() throws Exception {
        Path root = dir.resolve("fixtures/checkout");
        Path real = root.resolve("platform/m/src/main/java/Real.java");
        Path nested = root.resolve("platform/m/src/test/resources/fixtures/Skipped.java");
        Files.createDirectories(real.getParent());
        Files.createDirectories(nested.getParent());
        Files.writeString(real, ANNOTATION + "AAA-01\"})\nclass Real {}\n");
        Files.writeString(nested, ANNOTATION + "BBB-01\"})\nclass Skipped {}\n");

        assertThat(CodeScanner.scan(root)).containsOnlyKeys("AAA-01");
    }
}
