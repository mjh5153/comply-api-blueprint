package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/** Runs cases in direct or answer-sheet mode and writes manifest.json, results.jsonl and summary.json (spec §6). */
@Implements({"RKG-11"})
public final class EvalRun {
    static final ObjectMapper JSON = new ObjectMapper();

    public record Report(Path dir, int cases, int failedCases, Map<String, int[]> perScorer) {
    }

    private EvalRun() {
    }

    public static Report direct(List<EvalCase> cases, Function<EvalCase, JsonNode> predict, List<Scorer> scorers,
                                Path outDir) throws IOException {
        Map<String, JsonNode> outputs = new LinkedHashMap<>();
        Map<String, String> errors = new HashMap<>();
        for (EvalCase c : cases) {
            try {
                outputs.put(c.caseId(), predict.apply(c));
            } catch (RuntimeException e) {
                errors.put(c.caseId(), e.getClass().getSimpleName());
            }
        }
        return score("direct", cases, outputs, errors, scorers, outDir);
    }

    public static Report answerSheet(List<EvalCase> cases, Map<String, JsonNode> outputs, List<Scorer> scorers,
                                     Path outDir) throws IOException {
        return score("answer-sheet", cases, outputs, Map.of(), scorers, outDir);
    }

    private static Report score(String mode, List<EvalCase> cases, Map<String, JsonNode> outputs,
                                Map<String, String> predictErrors, List<Scorer> scorers, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        Map<String, int[]> perScorer = new TreeMap<>();
        Map<String, int[]> perTag = new TreeMap<>();
        int failed = 0;
        try (BufferedWriter results = Files.newBufferedWriter(outDir.resolve("results.jsonl"))) {
            for (EvalCase c : cases) {
                JsonNode out = outputs.get(c.caseId());
                ArrayNode assessments = JSON.createArrayNode();
                boolean ok = out != null && !predictErrors.containsKey(c.caseId());
                for (Scorer s : scorers) {
                    Feedback f = out == null ? new Feedback(s.name(), null, null,
                            predictErrors.getOrDefault(c.caseId(), "MissingOutput")) : Scorer.safely(s, c, out);
                    ok &= f.passed();
                    int[] tally = perScorer.computeIfAbsent(s.name(), k -> new int[2]);
                    tally[0] += f.passed() ? 1 : 0;
                    tally[1]++;
                    assessments.add(JSON.valueToTree(f));
                }
                int[] tag = perTag.computeIfAbsent(c.tags().path("stage").asText("untagged"), k -> new int[2]);
                tag[0] += ok ? 1 : 0;
                tag[1]++;
                failed += ok ? 0 : 1;
                ObjectNode row = JSON.createObjectNode();
                row.put("caseId", c.caseId()).put("revision", c.revision()).put("split", c.split());
                row.set("tags", c.tags());
                row.set("outputs", out == null ? JSON.nullNode() : out);
                row.set("assessments", assessments);
                results.write(JSON.writeValueAsString(row));
                results.newLine();
            }
        }
        ObjectNode manifest = JSON.createObjectNode();
        manifest.put("mode", mode).put("startedAt", Instant.now().toString())
                .put("gitSha", System.getenv().getOrDefault("GITHUB_SHA", "local"))
                .put("datasetHash", System.getProperty("eval.datasetHash", "n/a"));
        ObjectNode versions = manifest.putObject("scorers");
        scorers.forEach(s -> versions.put(s.name(), s.version()));
        JSON.writerWithDefaultPrettyPrinter().writeValue(outDir.resolve("manifest.json").toFile(), manifest);
        ObjectNode summary = JSON.createObjectNode();
        summary.put("cases", cases.size()).put("failedCases", failed);
        ObjectNode per = summary.putObject("perScorer");
        perScorer.forEach((k, v) -> per.putObject(k).put("passed", v[0]).put("total", v[1]));
        ObjectNode tags = summary.putObject("perTag");
        perTag.forEach((k, v) -> tags.putObject(k).put("passed", v[0]).put("total", v[1]));
        JSON.writerWithDefaultPrettyPrinter().writeValue(outDir.resolve("summary.json").toFile(), summary);
        return new Report(outDir, cases.size(), failed, perScorer);
    }
}
