package io.github.mjh5153.comply.adapters.evals;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The committed dataset-manifest.json matches the split files; with -Deval.rewriteManifest=true it is rewritten first. */
@Implements({"RKG-11"})
class ManifestHashesTest {
    @Test
    @Tag("RKG-11")
    @Tag("manifest")
    void RKG11_theDatasetManifestMatchesTheSplitFiles() throws Exception {
        Path root = EvalSchemas.root();
        if (Boolean.getBoolean("eval.rewriteManifest")) {
            ManifestHashes.write(root);
        }
        assertThat(EvalRun.JSON.readTree(root.resolve("dataset-manifest.json").toFile()))
                .as("dataset-manifest.json is stale: see ManifestHashes for the rewrite command")
                .isEqualTo(ManifestHashes.compute(root));
    }
}
