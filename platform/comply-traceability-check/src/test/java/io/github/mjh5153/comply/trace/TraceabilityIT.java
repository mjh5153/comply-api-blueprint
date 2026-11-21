package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class TraceabilityIT {

    static final String SPEC = "docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md";
    static final String SOURCE = "docs/source/Comply_Crawler_Architecture_and_Claude_CLI_Prompt.md";

    /** Its own report is written after it reads the reports, so the checker leaves it out of the mapping. */
    static final String SELF = TraceabilityIT.class.getName()
            + "#DECTRACE_PROC02_promptSpecPlanTestsAndCodeAlign";

    @Test
    @Tag("DEC-TRACE")
    @Tag("PROC-02")
    void DECTRACE_PROC02_promptSpecPlanTestsAndCodeAlign() throws Exception {
        Path root = RepoPaths.repoRoot();
        String phase = System.getProperty("comply.phase", "P1");
        boolean gate = Boolean.parseBoolean(System.getProperty("comply.gate", "false"));

        String start = System.getProperty("comply.buildStart", "");
        Instant buildStart = start.isBlank() || start.startsWith("${") ? null : Instant.parse(start);

        Traceability.Result result = Traceability.evaluate(root, root.resolve(SPEC), root.resolve(SOURCE), phase, gate,
                buildStart, SELF);
        MatrixWriter.write(result, RepoPaths.platformRoot().resolve("target/traceability"));

        assertThat(result.errors()).as("traceability errors (matrix: platform/target/traceability/matrix.md)").isEmpty();
    }
}
