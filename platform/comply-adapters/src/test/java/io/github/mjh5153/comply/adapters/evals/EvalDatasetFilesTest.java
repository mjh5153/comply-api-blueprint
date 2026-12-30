package io.github.mjh5153.comply.adapters.evals;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The committed seed dataset: every row matches its schema, every case is synthetic, and the splits are as planned. */
@Implements({"RKG-11", "RKG-25"})
class EvalDatasetFilesTest {
    static final Path ROOT = EvalSchemas.root();

    @ParameterizedTest
    @ValueSource(strings = {"dev", "regression"})
    @Tag("RKG-11")
    void RKG11_everyDatasetRowValidatesAgainstItsSchema(String split) throws Exception {
        for (String file : List.of("inputs", "expectations")) {
            List<String> lines = Files.readAllLines(ROOT.resolve(split).resolve(file + ".jsonl"));
            assertThat(lines).as(split + "/" + file).isNotEmpty();
            for (String line : lines) {
                JsonNode row = EvalRun.JSON.readTree(line);
                assertThat(EvalSchemas.errors(ROOT, file, row)).as(split + "/" + file + " " + row.get("caseId"))
                        .isEmpty();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "regression"})
    @Tag("RKG-11")
    void RKG11_everySeedCaseIsSyntheticAndOracleVerified(String split) throws Exception {
        for (EvalCase c : EvalDataset.load(ROOT, split)) {
            assertThat(c.source().get("type").asText()).as(c.caseId()).isEqualTo("SYNTHETIC");
            assertThat(c.source().get("labelStatus").asText()).as(c.caseId()).isEqualTo("SYNTHETIC_ORACLE_VERIFIED");
        }
    }

    @Test
    @Tag("RKG-25")
    void RKG25_everyDiffCaseCarriesAHumanSignificanceTag() throws Exception {
        List<EvalCase> diffs = EvalDataset.load(ROOT, "dev").stream().filter(c -> c.caseId().startsWith("diff-"))
                .toList();
        assertThat(diffs).hasSize(7);
        for (EvalCase c : diffs) {
            assertThat(c.tags().path("significance").asText()).as(c.caseId()).isIn("none", "editorial", "substantive");
            assertThat(c.source().get("author").asText()).as(c.caseId()).isEqualTo("rkg-1 plan");
        }
    }

    @Test
    @Tag("RKG-11")
    void RKG11_theRegressionSplitHoldsTheDefectAndHistoryCasesAndDevTheOtherCases() throws Exception {
        assertThat(EvalDataset.load(ROOT, "regression")).extracting(EvalCase::caseId)
                .containsExactly("carry-003", "carry-013");
        assertThat(EvalDataset.load(ROOT, "dev")).extracting(EvalCase::caseId).containsExactly("carry-001",
                "carry-002", "carry-004", "carry-005", "carry-006", "carry-007", "carry-008", "carry-009", "carry-010",
                "carry-011", "carry-012", "carry-014", "carry-015", "carry-016", "diff-001", "diff-002", "diff-003",
                "diff-004", "diff-005", "diff-006", "diff-007");
    }
}
