package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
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
                repo.resolve("docs/source/source.md"), "P1", gate);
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
    void DECTRACE_matrixFilesListEveryRowWithState() throws Exception {
        Path out = repo.resolve("out");
        MatrixWriter.write(evaluate(false), out);

        assertThat(Files.readString(out.resolve("matrix.md")))
                .contains("| SEC-01 |").contains("| ING-01 |").contains("pending");
        assertThat(Files.readString(out.resolve("matrix.json")))
                .contains("\"id\": \"PROC-03\"").contains("\"state\": \"verified\"");
    }
}
