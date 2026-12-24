package io.github.mjh5153.comply.adapters.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Implements({"RKG-11"})
class EvalDatasetTest {
    static final ObjectMapper JSON = new ObjectMapper();

    static String in(String id, String split) {
        return "{\"caseId\":\"" + id + "\",\"revision\":2,\"split\":\"" + split
                + "\",\"source\":{},\"tags\":{\"stage\":\"x\"},\"inputs\":{\"steps\":[]}}";
    }

    static String ex(String id) {
        return "{\"caseId\":\"" + id + "\",\"expectations\":{\"results\":[]}}";
    }

    /** Writes both files and a manifest; {@code hashOverride} replaces the inputs entry when non-null. */
    static void write(Path root, List<String> inputs, List<String> expectations, String hashOverride) throws IOException {
        Files.createDirectories(root.resolve("dev"));
        byte[] i = (String.join("\n", inputs) + "\n").getBytes(StandardCharsets.UTF_8);
        byte[] e = (String.join("\n", expectations) + "\n").getBytes(StandardCharsets.UTF_8);
        Files.write(root.resolve("dev/inputs.jsonl"), i);
        Files.write(root.resolve("dev/expectations.jsonl"), e);
        ObjectNode files = JSON.createObjectNode();
        files.put("dev/inputs.jsonl", hashOverride != null ? hashOverride : ContentHash.of(i).value());
        files.put("dev/expectations.jsonl", ContentHash.of(e).value());
        ObjectNode m = JSON.createObjectNode();
        m.set("files", files);
        JSON.writeValue(root.resolve("dataset-manifest.json").toFile(), m);
    }

    @Test
    @Tag("RKG-11")
    void RKG11_loadJoinsInputsAndExpectationsByCaseId(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "dev"), in("a-002", "dev")), List.of(ex("a-002"), ex("a-001")), null);
        List<EvalCase> cases = EvalDataset.load(root, "dev");
        assertThat(cases).extracting(EvalCase::caseId).containsExactly("a-001", "a-002");
        assertThat(cases.get(0).revision()).isEqualTo(2);
        assertThat(cases.get(0).expectations().has("results")).isTrue();
    }

    @Test
    @Tag("RKG-11")
    void RKG11_aHashMismatchFails(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "dev")), List.of(ex("a-001")), ContentHash.of(new byte[] {1}).value());
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("hash mismatch");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_aMissingManifestEntryFails(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "dev")), List.of(ex("a-001")), null);
        ObjectNode m = (ObjectNode) JSON.readTree(root.resolve("dataset-manifest.json").toFile());
        ((ObjectNode) m.get("files")).remove("dev/expectations.jsonl");
        JSON.writeValue(root.resolve("dataset-manifest.json").toFile(), m);
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("hash mismatch");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_anInputsRowWithoutExpectationsFails(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "dev"), in("a-002", "dev")), List.of(ex("a-001")), null);
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("no expectations for a-002");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_expectationsWithoutInputsFail(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "dev")), List.of(ex("a-001"), ex("a-009")), null);
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("expectations without inputs");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_duplicateCaseIdsFail(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "dev"), in("a-001", "dev")), List.of(ex("a-001")), null);
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("duplicate caseId in inputs");
        write(root, List.of(in("a-001", "dev")), List.of(ex("a-001"), ex("a-001")), null);
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("duplicate caseId in expectations");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_aRowInTheWrongSplitFails(@TempDir Path root) throws Exception {
        write(root, List.of(in("a-001", "holdout")), List.of(ex("a-001")), null);
        assertThatThrownBy(() -> EvalDataset.load(root, "dev")).hasMessageContaining("not dev");
    }
}
