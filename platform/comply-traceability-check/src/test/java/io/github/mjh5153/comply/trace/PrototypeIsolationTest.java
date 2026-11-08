package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-PROTO", "PRE-04"})
class PrototypeIsolationTest {

    private static final List<String> PROTOTYPE_PATHS = List.of("pom.xml", "src", "Dockerfile", "render.yaml");

    @Test
    @Tag("DEC-PROTO")
    void DECPROTO_prototypeFilesAreUnchangedSinceTheBranchBase() throws Exception {
        Path root = RepoPaths.repoRoot();
        String baseRef = System.getProperty("comply.prototype.base-ref", "origin/main");
        String base = Git.run(root, "merge-base", "HEAD", baseRef).strip();

        List<String> diff = new ArrayList<>(List.of("diff", "--name-only", base, "--"));
        diff.addAll(PROTOTYPE_PATHS);
        String changed = Git.run(root, diff.toArray(String[]::new)).strip();

        List<String> untracked = new ArrayList<>(List.of("ls-files", "--others", "--exclude-standard", "--"));
        untracked.addAll(PROTOTYPE_PATHS);
        String added = Git.run(root, untracked.toArray(String[]::new)).strip();

        assertThat(changed).as("prototype files modified relative to %s", base).isEmpty();
        assertThat(added).as("untracked files added under prototype paths").isEmpty();
    }
}
