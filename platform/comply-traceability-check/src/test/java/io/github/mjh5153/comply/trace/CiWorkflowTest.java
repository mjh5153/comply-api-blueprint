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
    static final String PERF = ".github/workflows/crawler-perf.yml";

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

    /** The top-level "on:" block, from "on:" up to the next top-level key, without trailing blank lines. */
    static String triggers(String workflow) {
        StringBuilder block = new StringBuilder();
        boolean inside = false;
        for (String line : workflow.lines().toList()) {
            if (!line.isBlank() && !line.startsWith(" ")) {
                inside = line.equals("on:");
            }
            if (inside) {
                block.append(line).append('\n');
            }
        }
        return block.toString().stripTrailing();
    }

    /** The workflow without its top-level "on:" block (and the blank lines that follow it). */
    static String withoutTriggers(String workflow) {
        StringBuilder rest = new StringBuilder();
        boolean inside = false;
        for (String line : workflow.lines().toList()) {
            if (!line.isBlank() && !line.startsWith(" ")) {
                inside = line.equals("on:");
            }
            if (!inside) {
                rest.append(line).append('\n');
            }
        }
        return rest.toString();
    }

    @Test
    @Tag("SEC-19")
    @Tag("TF-02")
    void SEC19_TF02_platformJobScansSecretsAndDependenciesAndBuildsWithTheWrapper() throws Exception {
        String platform = job(Files.readString(RepoPaths.repoRoot().resolve(CI)), "platform");

        assertThat(platform).isNotEmpty().contains(
                "fetch-depth: 0",
                "ghcr.io/gitleaks/gitleaks:v8.28.0 git /repo --config /repo/.gitleaks.toml --redact --exit-code 1",
                "org.owasp:dependency-check-maven:",
                "-DfailBuildOnCVSS=7",
                "-DnvdApiKeyEnvironmentVariable=NVD_API_KEY",
                "./platform/mvnw -B -f platform/pom.xml verify -Dcomply.phase=P1")
                .doesNotContain("-DnvdApiKey=");
        // The secret scan must not pass vacuously on a checkout without history.
        assertThat(platform).contains("test -d .git", "git rev-list --all --count");
    }

    /** SBOM generation covers only part of SEC-22 (P5 supply-chain scope), hence its own test. */
    @Test
    @Tag("SEC-22")
    void SEC22_platformJobGeneratesAndUploadsAnSbom() throws Exception {
        String platform = job(Files.readString(RepoPaths.repoRoot().resolve(CI)), "platform");

        assertThat(platform).contains(
                "org.cyclonedx:cyclonedx-maven-plugin:",
                "makeAggregateBom",
                "platform/target/bom.*");
    }

    /**
     * Guards branches and pull requests: the prototype part of the workflow (everything the base already had) must be
     * an exact prefix of the current file, so lines are only appended. The trigger block is left out of the comparison:
     * the platform copy runs only for the platform branch, and {@link #DECPROTO_ciRunsOnlyForThePlatformBranch()} pins
     * it. On a push to platform the merge-base with main is not HEAD, so this test is not vacuous there.
     */
    @Test
    @Tag("DEC-PROTO")
    void DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile() throws Exception {
        Path root = RepoPaths.repoRoot();
        String baseRef = System.getProperty("comply.prototype.base-ref", "origin/main");
        String base = Git.run(root, "merge-base", "HEAD", baseRef).strip();
        String baseWorkflow = Git.run(root, "show", base + ":" + CI);
        String current = Files.readString(root.resolve(CI));

        assertThat(withoutTriggers(current)).startsWith(withoutTriggers(baseWorkflow));
        // Readable second assertion; the blank separator line before the appended job is not part of the build job.
        assertThat(job(current, "build").stripTrailing()).isNotEmpty()
                .isEqualTo(job(baseWorkflow, "build").stripTrailing());
    }

    @Test
    @Tag("DEC-PROTO")
    void DECPROTO_ciRunsOnlyForThePlatformBranch() throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(CI));

        assertThat(triggers(workflow)).isEqualTo("""
                on:
                  push:
                    branches: [platform]
                  pull_request:
                    branches: [platform]""");
    }

    @Test
    @Tag("PRE-05")
    void PRE05_noWorkflowRunsTerraformPlanApplyImportOrDestroy() throws Exception {
        Path root = RepoPaths.repoRoot();
        try (Stream<Path> workflows = Files.list(root.resolve(".github/workflows"))) {
            for (Path workflow : workflows.toList()) {
                assertThat(Files.readString(workflow)).as(workflow.toString())
                        .doesNotContainPattern("terraform\\s+(-chdir=\\S+\\s+)?(plan|apply|import|destroy)\\b");
            }
        }
    }

    @Test
    @Tag("GCP-10")
    void GCP10_platformJobChecksTerraformFormatAndValidatesWithoutBackend() throws Exception {
        String platform = job(Files.readString(RepoPaths.repoRoot().resolve(CI)), "platform");

        assertThat(platform).contains(
                "hashicorp/setup-terraform@v3",
                "fmt -check -recursive",
                "init -backend=false -input=false",
                "env/$env validate");
    }

    @Test
    @Tag("SEC-22")
    void SEC22_imagesAreBuiltOnPlatformOnlyTaggedByCommitSignedKeylesslyAndCarryTheSbom() throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(CI));
        String images = job(workflow, "images");

        assertThat(images).isNotEmpty().contains(
                "needs: platform",
                "if: github.event_name == 'push' && github.ref == 'refs/heads/platform'",
                "id-token: write",
                "contents: read",
                "google-github-actions/auth@v2",
                "workload_identity_provider: ${{ vars.COMPLY_WIF_PROVIDER }}",
                "service_account: ${{ vars.COMPLY_DEPLOY_SA }}",
                "sigstore/cosign-installer@v3",
                "cosign sign --yes",
                "cosign attest --yes --type cyclonedx --predicate platform/target/bom.json");
        assertThat(images).contains("for module in comply-api comply-scan-worker comply-ingestion; do");
        // Images are tagged by the commit only, and signed by digest, never by a moving tag.
        assertThat(images).contains(":${{ github.sha }}").doesNotContain(":latest");
        assertThat(images).containsPattern("cosign sign --yes \"\\$\\{?\\w+\\}?@\\$\\{?\\w+\\}?\"");
        // No long-lived key: no secrets are read by this job.
        assertThat(images).doesNotContain("secrets.");
        assertThat(images).doesNotContain("refs/heads/main");
    }

    @Test
    @Tag("RGW-WEB-01")
    void RGWWEB01_webJobChecksTypesLintsTestsBuildsAndRunsTheImageTests() throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(CI));
        String web = job(workflow, "web");

        assertThat(web).isNotEmpty().contains(
                "# implements: RGW-WEB-01",
                "contents: read",
                "working-directory: web",
                "actions/setup-node@v4",
                "node-version-file: web/.nvmrc",
                "cache-dependency-path: web/package-lock.json");
        // Every check runs, in this order: types are current before lint, unit tests before the image.
        List<String> runs = web.lines().map(String::strip).filter(line -> line.startsWith("run: ")).toList();
        assertThat(runs).containsExactly(
                "run: npm ci",
                "run: npm run api:check",
                "run: npm run lint",
                "run: npm run lint:rules",
                "run: npm test",
                "run: npm run build",
                "run: npm run e2e:image",
                "run: npx playwright install --with-deps chromium",
                "run: npm run e2e");
        // The web job reads no secrets, gets no identity token and pushes nothing.
        assertThat(web).doesNotContain("secrets.", "id-token", "docker push", "needs:");
    }

    @Test
    @Tag("GCP-09")
    void GCP09_ciPullsEveryDockerHubImageThroughTheGoogleMirrorPinnedByDigest() throws Exception {
        Path root = RepoPaths.repoRoot();
        String workflow = Files.readString(root.resolve(CI));

        for (String name : List.of("platform", "web-journey")) {
            assertThat(job(workflow, name)).as(name).contains("TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/");
        }
        // Job-level only: the workflow head stays main's, for the DEC-PROTO prefix check.
        assertThat(withoutTriggers(workflow).split("\n  build:", 2)[0]).doesNotContain("TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX");

        String images = job(workflow, "images");
        assertThat(images).contains(
                "-Dspring-boot.build-image.builder=mirror.gcr.io/paketobuildpacks/builder-noble-java-tiny@sha256:ead07b167ab6e86955533bfc1f0900dbe138f2afd445e328808167cd3ba58efa",
                "-Dspring-boot.build-image.runImage=mirror.gcr.io/paketobuildpacks/ubuntu-noble-run-tiny@sha256:3ce6d9122f214bcb9607645d47e6ee4a1e8ab9fabb921673227bccde7d25a590",
                "-Dspring-boot.build-image.trustBuilder=true");
        // Docker 29 refuses Docker API versions below 1.40. Spring Boot 3.5.8+ negotiates a newer one, so the runner's
        // daemon is left alone; 3.5.6's image builder spoke 1.24 and needed the daemon minimum lowered.
        assertThat(images).doesNotContain("min-api-version", "systemctl restart docker");
        String bootParent = Files.readString(root.resolve("platform/pom.xml"))
                .replaceAll("(?s).*<artifactId>spring-boot-starter-parent</artifactId>\\s*<version>([^<]+)</version>.*", "$1");
        int[] boot = java.util.Arrays.stream(bootParent.split("\\.")).mapToInt(Integer::parseInt).toArray();
        assertThat(boot[0] * 1_000_000 + boot[1] * 1_000 + boot[2]).as("Spring Boot %s", bootParent)
                .isGreaterThanOrEqualTo(3_005_008);

        List<String> froms = Files.readString(root.resolve("web/Dockerfile")).lines()
                .filter(line -> line.startsWith("FROM ")).toList();
        assertThat(froms).hasSize(2).allSatisfy(from -> assertThat(from)
                .startsWith("FROM mirror.gcr.io/")
                .containsPattern("@sha256:[0-9a-f]{64}"));
    }

    @Test
    @Tag("GCP-09")
    @Tag("SEC-20")
    @Tag("SEC-21")
    void GCP09_SEC20_SEC21_greenPlatformPushesDeployDevByDigestApiFirst() throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(CI));

        String images = job(workflow, "images");
        assertThat(images).contains(
                "api_digest: ${{ steps.build.outputs.api_digest }}",
                "scan_worker_digest: ${{ steps.build.outputs.scan_worker_digest }}",
                "ingestion_digest: ${{ steps.build.outputs.ingestion_digest }}",
                "id: build",
                ">> \"$GITHUB_OUTPUT\"");

        String deploy = job(workflow, "deploy-dev");
        assertThat(deploy).isNotEmpty().contains(
                "needs: [images, build, web, web-journey]",
                "if: github.event_name == 'push' && github.ref == 'refs/heads/platform'",
                "environment: dev",
                "group: deploy-dev",
                "cancel-in-progress: false",
                "id-token: write",
                "contents: read",
                "google-github-actions/auth@v2",
                "workload_identity_provider: ${{ vars.COMPLY_WIF_PROVIDER }}",
                "service_account: ${{ vars.COMPLY_DEPLOY_SA }}",
                "google-github-actions/setup-gcloud@v2",
                "PROJECT: ${{ vars.COMPLY_PROJECT }}",
                "REGION: ${{ vars.COMPLY_REGION }}",
                "API_DIGEST: ${{ needs.images.outputs.api_digest }}",
                "SCAN_WORKER_DIGEST: ${{ needs.images.outputs.scan_worker_digest }}",
                "INGESTION_DIGEST: ${{ needs.images.outputs.ingestion_digest }}");
        // API first (its new revision migrates the schema and must be ready), then the worker, then the ingestion job.
        int api = deploy.indexOf("gcloud run services update comply-api --image=\"$REGISTRY/comply-api@$API_DIGEST\"");
        int worker = deploy.indexOf(
                "gcloud run services update comply-scan-worker --image=\"$REGISTRY/comply-scan-worker@$SCAN_WORKER_DIGEST\"");
        int ingestion = deploy.indexOf(
                "gcloud run jobs update comply-ingestion --image=\"$REGISTRY/comply-ingestion@$INGESTION_DIGEST\"");
        // Only the head of platform deploys; an older or re-run workflow must not move dev backwards.
        assertThat(deploy).contains("commits/platform", "GH_TOKEN: ${{ github.token }}", "id: head",
                ": \"${REGISTRY:?COMPLY_REGISTRY is not set}\"",
                "\"${PROJECT:?COMPLY_PROJECT is not set}\"",
                "\"${REGION:?COMPLY_REGION is not set}\"");
        assertThat(deploy.split("if: steps.head.outputs.current == 'true'", -1)).hasSize(4);
        assertThat(deploy.indexOf("id: head")).isPositive().isLessThan(deploy.indexOf("google-github-actions/auth@v2"));
        assertThat(api).isPositive();
        assertThat(worker).isGreaterThan(api);
        assertThat(ingestion).isGreaterThan(worker);
        assertThat(deploy).contains("set -euo pipefail")
                .doesNotContain("--async", "terraform", ":latest", ":${{ github.sha }}", "secrets.", "refs/heads/main");
        assertThat(deploy.toLowerCase()).doesNotContain("prod");
    }

    @Test
    @Tag("PERF-01")
    @Tag("PERF-02")
    @Tag("PERF-05")
    @Tag("PERF-07")
    void PERF01_PERF02_PERF05_PERF07_perfWorkflowGatesOnTargetsPolitenessAndFetchTrendWithoutCloudAccess()
            throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(PERF));

        assertThat(workflow).contains("workflow_dispatch:", "timeout-minutes: 300",
                "--mode container", "uses: bencherdev/bencher@v0.6.20",
                "--project comply-crawler", "--testbed gha-ubuntu-1cpu-1g", "--adapter json", "--error-on-alert",
                "--threshold-measure target-breaches --threshold-metric value --threshold-test static --threshold-upper-boundary 0",
                "--threshold-measure politeness-violations --threshold-metric value --threshold-test static --threshold-upper-boundary 0",
                "--threshold-measure fetch-latency --threshold-metric p95 --threshold-test percentage --threshold-max-sample-size 1 --threshold-upper-boundary 0.20",
                "--thresholds-reset", "BENCHER_API_KEY: ${{ secrets.BENCHER_API_KEY }}",
                "TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/", "retention-days: 90");
        // No cloud access (PERF-07): no workload identity, no OIDC token, no gcloud.
        assertThat(workflow).doesNotContain("id-token", "google-github-actions", "gcloud", "COMPLY_WIF_PROVIDER");
        // Manual for now: cron runs only from the default branch, which the platform never touches.
        assertThat(workflow).doesNotContain("schedule:", "cron:");
        // A push of the workflow file itself runs only the smoke scenario, and smoke is never sent to Bencher.
        assertThat(workflow).contains("push:", "branches: [platform]",
                "paths: ['.github/workflows/crawler-perf.yml']",
                "github.event_name == 'push' && 'smoke' || github.event.inputs.scenario || 'weekly'",
                "github.event_name != 'push' && github.event.inputs.scenario != 'smoke'");
        // Failure gating: the harness step may fail, but the job fails afterwards.
        assertThat(workflow).contains("continue-on-error: true", "io.github.mjh5153.comply.perf.PerfMain",
                "permissions:\n  contents: read", "--out results.json", "--file results.json");
        assertThat(workflow).containsPattern("steps\\.perf\\.outcome == 'failure'\\n\\s+run: \\|(\\n[^\\n]*)*?\\n\\s+exit 1");
        assertThat(workflow).doesNotContain("GITHUB_TOKEN");
        // The key is never exposed to pull requests.
        assertThat(workflow).doesNotContain("pull_request");
    }
}
