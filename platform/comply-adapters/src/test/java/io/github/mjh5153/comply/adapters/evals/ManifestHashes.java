package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Computes dataset-manifest.json from the split files: the sha256 of every {@code <split>/inputs.jsonl} and
 * {@code <split>/expectations.jsonl}, and each case's split and label status. After adding or changing a case, run
 * (from {@code platform/}):
 * <pre>./mvnw -q -pl comply-adapters -am test -Dtest=ManifestHashesTest -Deval.rewriteManifest=true -Dsurefire.failIfNoSpecifiedTests=false</pre>
 * Without the property, {@code ManifestHashesTest} only checks that the committed manifest is current.
 */
@Implements({"RKG-11"})
public final class ManifestHashes {
    static final String DATASET_VERSION = "rkg-0.1";
    static final String CREATED = "2026-12-24";

    private ManifestHashes() {
    }

    public static void main(String[] args) throws IOException {
        write(Path.of(args.length > 0 ? args[0] : "evals/regulatory-intelligence"));
    }

    static void write(Path root) throws IOException {
        Files.writeString(root.resolve("dataset-manifest.json"),
                EvalRun.JSON.writerWithDefaultPrettyPrinter().writeValueAsString(compute(root)) + "\n",
                StandardCharsets.UTF_8);
    }

    static JsonNode compute(Path root) throws IOException {
        ObjectNode manifest = EvalRun.JSON.createObjectNode();
        manifest.put("datasetVersion", DATASET_VERSION).put("created", CREATED);
        ObjectNode files = manifest.putObject("files");
        ObjectNode cases = manifest.putObject("cases");
        List<Path> splits = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(root)) {
            dirs.filter(d -> Files.isRegularFile(d.resolve("inputs.jsonl"))).sorted().forEach(splits::add);
        }
        for (Path split : splits) {
            for (String name : List.of("expectations.jsonl", "inputs.jsonl")) {
                Path f = split.resolve(name);
                files.put(split.getFileName() + "/" + name, ContentHash.of(Files.readAllBytes(f)).value());
            }
            for (String line : Files.readAllLines(split.resolve("inputs.jsonl"))) {
                if (!line.isBlank()) {
                    JsonNode row = EvalRun.JSON.readTree(line);
                    cases.putObject(row.get("caseId").asText()).put("split", row.get("split").asText())
                            .put("labelStatus", row.path("source").path("labelStatus").asText());
                }
            }
        }
        return manifest;
    }
}
