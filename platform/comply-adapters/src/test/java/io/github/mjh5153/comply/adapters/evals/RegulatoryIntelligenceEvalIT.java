package io.github.mjh5153.comply.adapters.evals;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The RKG-0 seed cases in direct mode (each case in a fresh ScenarioWorld, through the real services on the shared
 * test PostgreSQL), then re-scored in answer-sheet mode from the direct run's results.jsonl.
 */
@Implements({"RKG-11", "RKG-01", "RKG-02", "RKG-03", "RKG-04", "RKG-05"})
@Tag("eval")
class RegulatoryIntelligenceEvalIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final Path ROOT = EvalSchemas.root();

    @ParameterizedTest
    @ValueSource(strings = {"dev", "regression"})
    @Tag("RKG-11")
    void RKG11_everySeedCasePassesInDirectModeAndAgainInAnswerSheetMode(String split) throws Exception {
        List<EvalCase> cases = EvalDataset.load(ROOT, split);
        Path out = Path.of("target/eval-reports").resolve(split + "-" + System.currentTimeMillis());
        EvalRun.Report direct = EvalRun.direct(cases, c -> new ScenarioWorld(DB).execute(c), Scorers.all(),
                out.resolve("direct"));

        Map<String, JsonNode> sheet = new HashMap<>();
        for (String line : Files.readAllLines(direct.dir().resolve("results.jsonl"))) {
            JsonNode row = EvalRun.JSON.readTree(line);
            assertThat(EvalSchemas.errors(ROOT, "result", row)).as("result row " + row.get("caseId")).isEmpty();
            if (!row.get("outputs").isNull()) {
                assertThat(EvalSchemas.errors(ROOT, "outputs", row.get("outputs")))
                        .as("outputs of " + row.get("caseId")).isEmpty();
            }
            sheet.put(row.get("caseId").asText(), row.get("outputs"));
        }
        EvalRun.Report rescored = EvalRun.answerSheet(cases, sheet, Scorers.all(), out.resolve("answer-sheet"));

        assertThat(direct.failedCases()).as("see %s", direct.dir().resolve("results.jsonl")).isZero();
        assertThat(rescored.failedCases()).isZero();
        assertThat(direct.cases()).isEqualTo(cases.size()).isPositive();
    }
}
