package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TraceabilityRulesTest {

    @TempDir
    static Path repo;

    @BeforeAll
    static void copyFixtureRepository() throws Exception {
        Path fixture = Path.of(TraceabilityRulesTest.class.getResource("/fixtures/repo").toURI());
        try (Stream<Path> files = Files.walk(fixture)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String relative = fixture.relativize(file).toString().replace(".java.txt", ".java");
                Path target = repo.resolve(relative);
                Files.createDirectories(target.getParent());
                Files.copy(file, target);
            }
        }
        Path source = repo.resolve("docs/source/source.md");
        String hash = Hashing.sha256Hex(Files.readAllBytes(source));
        Path spec = repo.resolve("docs/superpowers/specs/spec.md");
        Files.writeString(spec, Files.readString(spec).replace("HASH", hash), StandardCharsets.UTF_8);
    }

    private static Traceability.Result evaluate(boolean gate) throws Exception {
        return Traceability.evaluate(repo, repo.resolve("docs/superpowers/specs/spec.md"),
                repo.resolve("docs/source/source.md"), "P1", gate, null, null);
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-02")
    void DECTRACE_PROC02_reportsNamingTagUnknownIdAndPlanCoverageViolations() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 4:") && e.contains("noIdPrefix"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 4:") && e.contains("ARCH22_SEC01_tagsDisagreeWithName"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 5:") && e.contains("NOPE99"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 5:") && e.contains("ZZZ-01"));
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 7: PROC-03"));
        assertThat(result.errors()).noneMatch(e -> e.contains("ING-01"));
        assertThat(result.errors()).noneMatch(e -> e.contains("helperIsNotATest"));
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_implementedRowNeedsPassingTestsAndCodeOrEvidence() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.entry("SEC-01").verified()).isFalse();
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: ARCH-22") && e.contains("FAILED"));
        assertThat(result.entry("PROC-03").verified()).isTrue();
        assertThat(result.entry("ING-01").state()).isEqualTo("pending");
        assertThat(result.entry("SEC-01").codeLocations()).anyMatch(l -> l.endsWith("Impl.java:1"));
        assertThat(result.entry("ARCH-22").codeLocations()).anyMatch(l -> l.endsWith("V1__x.sql:1"));
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_gateModeFailsDueRowsThatAreNotImplementedAndVerified() throws Exception {
        Path spec = repo.resolve("docs/superpowers/specs/spec.md");
        String original = Files.readString(spec);
        try {
            Files.writeString(spec, original.replace("| P | IMPLEMENTED |", "| P | PLANNED |"));
            assertThat(evaluate(false).errors()).noneMatch(e -> e.startsWith("gate: PROC-03"));
            assertThat(evaluate(true).errors()).anyMatch(e -> e.startsWith("gate: PROC-03"));
        } finally {
            Files.writeString(spec, original);
        }
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_mappedTestOutcomesApplyToEveryVerificationKind() throws Exception {
        Traceability.Result result = evaluate(false);

        // C row whose mapped test FAILED
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: CFG-01") && e.contains("FAILED"));
        // P row whose mapped test never ran, although the evidence record cites it
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: EVD-01") && e.contains("NOT RUN"));
        // C row whose mapped test was skipped
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: SKP-01") && e.contains("SKIPPED"));
        // A: row that the ADR does not cite
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: ADE-02") && e.contains("ADR-001"));
        assertThat(result.errors()).noneMatch(e -> e.startsWith("rule 6: ADE-01"));
        // T row with a passing test but no code location
        assertThat(result.errors()).anyMatch(e -> e.startsWith("rule 6: NOC-01") && e.contains("no @Implements"));
        assertThat(result.entry("CFG-01").verified()).isFalse();
        assertThat(result.entry("EVD-01").verified()).isFalse();
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_stateIsVerifiedReadyOpenPendingByEvidenceAndStatus() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.entry("PROC-03").state()).isEqualTo("verified");
        assertThat(result.entry("ADE-01").state()).isEqualTo("verified");
        assertThat(result.entry("RDY-01").state()).isEqualTo("ready");
        assertThat(result.entry("OPN-01").state()).isEqualTo("open");
        assertThat(result.entry("SEC-01").state()).isEqualTo("open");
        assertThat(result.entry("CFG-01").state()).isEqualTo("open");
        assertThat(result.entry("ING-01").state()).isEqualTo("pending");
        assertThat(result.errors()).noneMatch(e -> e.startsWith("rule 6: RDY-01") || e.startsWith("rule 6: OPN-01"));
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_gateModeTreatsReadyAndOpenRowsAsFailures() throws Exception {
        List<String> errors = evaluate(true).errors();

        assertThat(errors).anyMatch(e -> e.startsWith("gate: RDY-01"));
        assertThat(errors).anyMatch(e -> e.startsWith("gate: OPN-01"));
        assertThat(errors).noneMatch(e -> e.startsWith("gate: PROC-03"));
        assertThat(errors).noneMatch(e -> e.startsWith("gate: ING-01"));
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_xmlCommentFormIsRecordedWithoutTrailingDashes() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.entry("CFG-01").codeLocations()).anyMatch(l -> l.endsWith("pom.xml:2"));
        assertThat(result.errors()).noneMatch(e -> e.startsWith("rule 5: code cites unknown id CFG-01"));
        assertThat(result.errors()).noneMatch(e -> e.contains("--"));
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_testOutcomesAreCarriedIntoEntries() throws Exception {
        Traceability.Result result = evaluate(false);

        assertThat(result.entry("SEC-01").testOutcomes())
                .containsEntry("x.GoodTest#SEC01_rejectsOtherTenant", "PASSED")
                .containsEntry("x.GoodTest#ARCH22_SEC01_tagsDisagreeWithName", "FAILED");
        assertThat(result.entry("SKP-01").testOutcomes()).containsEntry("x.GoodTest#SKP01_skipped", "SKIPPED");
        assertThat(result.entry("EVD-01").testOutcomes()).containsEntry("x.GoodTest#EVD01_neverRan", "NOT RUN");
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_reportsOlderThanTheBuildStartAreIgnored() throws Exception {
        Path report = repo.resolve("platform/mod/target/surefire-reports/TEST-x.GoodTest.xml");
        FileTime original = Files.getLastModifiedTime(report);
        try {
            Instant now = Instant.now();
            Files.setLastModifiedTime(report, FileTime.from(now.minusSeconds(3600)));

            Traceability.Result stale = Traceability.evaluate(repo, repo.resolve("docs/superpowers/specs/spec.md"),
                    repo.resolve("docs/source/source.md"), "P1", false, now.minusSeconds(60), null);
            assertThat(stale.freshnessChecked()).isTrue();
            assertThat(stale.entry("SEC-01").testOutcomes()).containsEntry("x.GoodTest#SEC01_rejectsOtherTenant", "NOT RUN");
            assertThat(stale.entry("RDY-01").state()).isEqualTo("open");

            Files.setLastModifiedTime(report, FileTime.from(now));
            Traceability.Result fresh = Traceability.evaluate(repo, repo.resolve("docs/superpowers/specs/spec.md"),
                    repo.resolve("docs/source/source.md"), "P1", false, now.minusSeconds(60), null);
            assertThat(fresh.entry("RDY-01").state()).isEqualTo("ready");
        } finally {
            Files.setLastModifiedTime(report, original);
        }
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_matrixWithoutBuildStartSaysFreshnessIsUnchecked() throws Exception {
        Path out = repo.resolve("out-unchecked");
        MatrixWriter.write(evaluate(false), out);
        assertThat(Files.readString(out.resolve("matrix.md"))).contains("report freshness unchecked");
        assertThat(Files.readString(out.resolve("matrix.json"))).contains("\"freshnessChecked\": false");

        Path outChecked = repo.resolve("out-checked");
        MatrixWriter.write(Traceability.evaluate(repo, repo.resolve("docs/superpowers/specs/spec.md"),
                repo.resolve("docs/source/source.md"), "P1", false, Instant.now().minusSeconds(3600), null), outChecked);
        assertThat(Files.readString(outChecked.resolve("matrix.md"))).doesNotContain("report freshness unchecked");
        assertThat(Files.readString(outChecked.resolve("matrix.json"))).contains("\"freshnessChecked\": true");
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_matrixShowsOutcomesQuotesAndErrors() throws Exception {
        Path out = repo.resolve("out-detail");
        MatrixWriter.write(evaluate(false), out);

        String md = Files.readString(out.resolve("matrix.md"));
        assertThat(md).contains("x.GoodTest#SEC01_rejectsOtherTenant: PASSED")
                .contains("x.GoodTest#SKP01_skipped: SKIPPED")
                .contains("x.GoodTest#EVD01_neverRan: NOT RUN")
                .contains("Tenants are isolated.")
                .contains("## Errors").contains("rule 6: CFG-01");
        assertThat(Files.readString(out.resolve("matrix.json")))
                .contains("{\"test\": \"x.GoodTest#CFG01_checkFails\", \"outcome\": \"FAILED\"}");
    }

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-10")
    void DECTRACE_PROC10_evaluatingTestIsLeftOutOfOutcomeMapping() throws Exception {
        Path spec = repo.resolve("docs/superpowers/specs/spec.md");
        Path source = repo.resolve("docs/source/source.md");

        // Without a self key, the test with no report counts as NOT RUN.
        Traceability.Result withoutSelf = evaluate(false);
        assertThat(withoutSelf.entry("SLF-01").state()).isEqualTo("open");
        assertThat(withoutSelf.entry("SLF-01").testOutcomes())
                .containsEntry("x.GoodTest#SLF01_evaluatesTheRepository", "NOT RUN");

        // With its key as self, it is not mapped and the other passing test makes the row ready.
        Traceability.Result withSelf = Traceability.evaluate(repo, spec, source, "P1", true, null,
                "x.GoodTest#SLF01_evaluatesTheRepository");
        assertThat(withSelf.entry("SLF-01").state()).isEqualTo("ready");
        assertThat(withSelf.entry("SLF-01").testOutcomes()).containsOnlyKeys("x.GoodTest#SLF01_otherTestPasses");
        assertThat(withSelf.errors()).noneMatch(e -> e.contains("SLF01_evaluatesTheRepository"));
        assertThat(withSelf.errors()).anyMatch(e -> e.startsWith("gate: SLF-01"));
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_matrixEscapesPipesInTestAndCodeCells() throws Exception {
        Traceability.Entry entry = new Traceability.Entry(
                new RequirementRow("PIP-01", "P1", "a|b", "1", "T", "PLANNED"), "open",
                java.util.Map.of("x.T#a|b", "PASSED"), List.of("dir|x/File.java:1"), false);
        Path out = repo.resolve("out-pipes");
        MatrixWriter.write(new Traceability.Result(List.of(), java.util.Map.of("PIP-01", entry), true), out);

        String row = Files.readAllLines(out.resolve("matrix.md")).stream()
                .filter(l -> l.startsWith("| PIP-01 |")).findFirst().orElseThrow();
        assertThat(row).contains("x.T#a\\|b: PASSED").contains("dir\\|x/File.java:1").contains("a\\|b");
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_matrixFilesListEveryRowWithState() throws Exception {
        Path out = repo.resolve("out");
        MatrixWriter.write(evaluate(false), out);

        assertThat(Files.readString(out.resolve("matrix.md")))
                .contains("| SEC-01 |").contains("| ING-01 |").contains("pending");
        assertThat(Files.readString(out.resolve("matrix.json")))
                .contains("\"id\": \"PROC-03\"").contains("\"state\": \"verified\"");
    }
}
