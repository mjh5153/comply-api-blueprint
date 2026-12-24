package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Loads a split: <split>/inputs.jsonl joined with <split>/expectations.jsonl, checked against the manifest. */
@Implements({"RKG-11"})
public final class EvalDataset {
    private EvalDataset() {
    }

    public static List<EvalCase> load(Path root, String split) throws IOException {
        JsonNode manifest = EvalRun.JSON.readTree(root.resolve("dataset-manifest.json").toFile());
        Path inputs = root.resolve(split).resolve("inputs.jsonl");
        Path expectations = root.resolve(split).resolve("expectations.jsonl");
        for (Path p : List.of(inputs, expectations)) {
            String rel = root.relativize(p).toString().replace('\\', '/');
            String expected = manifest.path("files").path(rel).asText(null);
            String actual = ContentHash.of(Files.readAllBytes(p)).value();
            if (!actual.equals(expected)) {
                throw new IllegalStateException("dataset file hash mismatch: " + rel);
            }
        }
        Map<String, JsonNode> exp = new LinkedHashMap<>();
        for (String line : Files.readAllLines(expectations)) {
            if (!line.isBlank()) {
                JsonNode n = EvalRun.JSON.readTree(line);
                if (exp.put(n.get("caseId").asText(), n.get("expectations")) != null) {
                    throw new IllegalStateException("duplicate caseId in expectations: " + n.get("caseId").asText());
                }
            }
        }
        List<EvalCase> cases = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String line : Files.readAllLines(inputs)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n = EvalRun.JSON.readTree(line);
            String id = n.get("caseId").asText();
            if (!seen.add(id)) {
                throw new IllegalStateException("duplicate caseId in inputs: " + id);
            }
            if (!split.equals(n.path("split").asText())) {
                throw new IllegalStateException("case " + id + " is in split " + n.path("split").asText()
                        + ", not " + split);
            }
            JsonNode e = exp.remove(id);
            if (e == null) {
                throw new IllegalStateException("no expectations for " + id);
            }
            cases.add(new EvalCase(id, n.get("revision").asInt(), n.get("split").asText(), n.get("source"),
                    n.get("tags"), n.get("inputs"), e));
        }
        if (!exp.isEmpty()) {
            throw new IllegalStateException("expectations without inputs: " + exp.keySet());
        }
        return cases;
    }
}
