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

        assertThat(TestReports.isReport(before, start)).isFalse();
        assertThat(TestReports.isReport(sameSecond, start.plusMillis(900))).isTrue();
        assertThat(TestReports.isReport(after, start)).isTrue();
        assertThat(TestReports.isReport(inFixtures, start)).isFalse();
        assertThat(TestReports.isReport(wrongName, start)).isFalse();
        assertThat(TestReports.isReport(before, null)).isTrue();
    }
}
