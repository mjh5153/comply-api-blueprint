package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class CiWorkflowTest {

    static final String CI = ".github/workflows/ci.yml";

    /** Text of a top-level job: from "  name:" up to the next two-space-indented key, or end of file. */
    static String job(String workflow, String name) {
        List<String> lines = workflow.lines().toList();
        StringBuilder block = new StringBuilder();
        boolean inside = false;
        for (String line : lines) {
            if (line.matches("^  [A-Za-z0-9_-]+:\\s*$")) {
                inside = line.trim().equals(name + ":");
            }
            if (inside) {
                block.append(line).append('\n');
            }
        }
        return block.toString();
    }

    @Test
    @Tag("SEC-19")
    @Tag("TF-02")
    void SEC19_TF02_platformJobScansSecretsAndDependenciesAndBuildsWithTheWrapperAndEmitsAnSbom() throws Exception {
        String platform = job(Files.readString(RepoPaths.repoRoot().resolve(CI)), "platform");

        assertThat(platform).isNotEmpty().contains(
                "fetch-depth: 0",
                "ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --exit-code 1",
                "org.owasp:dependency-check-maven:",
                "-DfailBuildOnCVSS=7",
                "org.cyclonedx:cyclonedx-maven-plugin:",
                "./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1");
    }

    @Test
    @Tag("DEC-PROTO")
    void DECPROTO_prototypeBuildJobIsUnchangedFromTheBranchBase() throws Exception {
        Path root = RepoPaths.repoRoot();
        String baseRef = System.getProperty("comply.prototype.base-ref", "origin/main");
        String base = Git.run(root, "merge-base", "HEAD", baseRef).strip();
        String baseWorkflow = Git.run(root, "show", base + ":" + CI);
        String current = Files.readString(root.resolve(CI));

        // The blank separator line before the appended job is not part of the build job.
        assertThat(job(current, "build").stripTrailing()).isNotEmpty()
                .isEqualTo(job(baseWorkflow, "build").stripTrailing());
    }

    @Test
    @Tag("PRE-05")
    void PRE05_noWorkflowRunsTerraformPlanApplyOrImportAndPlatformOnlyValidatesWithoutBackend() throws Exception {
        Path root = RepoPaths.repoRoot();
        try (Stream<Path> workflows = Files.list(root.resolve(".github/workflows"))) {
            for (Path workflow : workflows.toList()) {
                assertThat(Files.readString(workflow)).as(workflow.toString())
                        .doesNotContainPattern("terraform\\s+(-chdir=\\S+\\s+)?(plan|apply|import|destroy)\\b");
            }
        }
        String platform = job(Files.readString(root.resolve(CI)), "platform");
        assertThat(platform).contains(
                "hashicorp/setup-terraform@v3",
                "init -backend=false -input=false",
                "env/$env validate");
    }
}
