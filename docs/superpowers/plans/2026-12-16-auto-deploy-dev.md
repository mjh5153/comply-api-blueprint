# Automatic dev deploy Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- CI pulls every Docker Hub image through `mirror.gcr.io`, so it can go green again.
- After every green push to `platform`, a `deploy-dev` job points dev's `comply-api`, `comply-scan-worker` and
  `comply-ingestion` at the digests `images` just pushed.
- `ops/dev/live_images.py` prints dev's live digests as tfvars lines, so Terraform can be brought in step.
- Nothing leaves this machine: no push, no `gcloud`, no `terraform`, no GitHub settings change.

**Architecture:**
- `.github/workflows/ci.yml`: job-level Testcontainers mirror prefix; pinned mirror builder and run image in `images`;
  `images` outputs its three digests; a new `deploy-dev` job runs `gcloud run services|jobs update --image=...@sha256:...`.
- `web/Dockerfile`: `FROM` lines through `mirror.gcr.io`, digests unchanged.
- `CiWorkflowTest` pins all of it.
- Docs: ADR-015, the runbook's "Platform deploy branch" section, `ops/dev/README.md`.

**Tech Stack:** GitHub Actions; Java 17, JUnit 5 with AssertJ (`comply-traceability-check`); Python 3 standard library
with `unittest` (`ops/dev`). No dependency changes.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-16-auto-deploy-dev-design.md`, approved at Gate A on 2026-12-16 ("Approve", on 36264b2), with amendment D8 (§7, "google mirror", same message).
- Context: ADR-014 (platform deploy branch); `docs/runbooks/operations.md` "Platform deploy branch".

**Status:** Gate B approved 2026-12-16 ("Approve", on a977dcf). Executing.

## Decisions for Gate B

1. **D1: requirement tags.** The mirror test carries `@Tag("GCP-09")` ("Immutable deployable images": every base and builder image is pinned by digest). The deploy test carries `@Tag("GCP-09")`, `@Tag("SEC-20")` and `@Tag("SEC-21")` (digest deploys, WIF, the least-privilege deploy account). No new requirement IDs.
2. **D2: four tasks.** 1 mirror; 2 digest outputs and `deploy-dev`; 3 `ops/dev/live_images.py`; 4 ADR and runbook.
3. **D3: local proof of the mirror.** Task 1 builds `web/Dockerfile` and one service image (`comply-ingestion`) locally through the mirror, without pushing. The rest is proven by the first CI run.
4. **D4: the `deploy-dev` job and the live-images script cannot be run locally** (they need GCP). Their first real run is rollout step 3, after approval. The script's JSON paths are the documented Cloud Run v1 shapes (`spec.template.spec.containers[0].image` for a service, `spec.template.spec.template.spec.containers[0].image` for a job); the first approved run confirms them.
5. **D5: `platform` branch.** After the final review, the local `platform` branch fast-forwards to the final commit. Pushing it is rollout step 2 and needs approval, after step 1 (the GitHub `dev` environment and its variables).

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.** New test methods start with the IDs without hyphens and carry one `@Tag` per ID.
- **Exact values:**
  - Testcontainers env (job level, `platform` and `web-journey` only): `TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/`
  - web `FROM`: `mirror.gcr.io/library/node:26.14.0-alpine@sha256:454d0b047f8c94058fee4e5c4c05c6ff84eb61989321c334cbb6f343f295a9eb` and `mirror.gcr.io/nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03`
  - builder: `mirror.gcr.io/paketobuildpacks/builder-noble-java-tiny@sha256:ead07b167ab6e86955533bfc1f0900dbe138f2afd445e328808167cd3ba58efa`
  - run image: `mirror.gcr.io/paketobuildpacks/ubuntu-noble-run-tiny@sha256:3ce6d9122f214bcb9607645d47e6ee4a1e8ab9fabb921673227bccde7d25a590`
  - digest outputs: `api_digest`, `scan_worker_digest`, `ingestion_digest`
  - environment: `dev`; concurrency group: `deploy-dev`, `cancel-in-progress: false`
  - new variables (environment `dev`): `COMPLY_PROJECT`, `COMPLY_REGION`
- **Unchanged:** the `build` job and everything before `platform:` in `ci.yml` (DEC-PROTO prefix); `-Dcomply.prototype.base-ref=origin/main`; the root `Dockerfile` (Render prototype); test code's own image names; Terraform.
- **No `:latest`** anywhere in the `images` or `deploy-dev` jobs; no `--async`; no `terraform`; no `secrets.`.
- **No dependency changes:** no `pom.xml`, no `package.json` changes.
- **Python:** standard library only; scripts run with `python3 -I`; no `gcloud` call in tests.

### Safety

- **Cloud and GitHub.** No `gcloud`, no `terraform`, no GCP authentication, no image push, no deploy, no `gh` writes (no variables, no environments, no re-runs).
- **Docker** (local only): pulls through `mirror.gcr.io` and local builds are allowed; no `docker push`, no `docker login`.
- **Git.** No push. No change to `main` or the main checkout. Stage by explicit path. No amend, rebase or squash. No attribution lines.

### Commands

Maven and Docker need the Bash sandbox disabled.

- CI tests: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='CiWorkflowTest' -Dsurefire.failIfNoSpecifiedTests=false`
- Module tests: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dcomply.phase=RGW-5`
- Python tests: `python3 -I -m unittest discover -s ops/dev -p 'test_*.py'`
- Docker: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock`

---

### Task 1: CI pulls Docker Hub images through `mirror.gcr.io`

**Files:**
- Modify: `.github/workflows/ci.yml` (`platform` job, `web-journey` job, `images` job's build-image command)
- Modify: `web/Dockerfile:3`, `:11`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java`

- [ ] **Step 1: Write the failing test.** Add to `CiWorkflowTest`:

```java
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

        List<String> froms = Files.readString(root.resolve("web/Dockerfile")).lines()
                .filter(line -> line.startsWith("FROM ")).toList();
        assertThat(froms).hasSize(2).allSatisfy(from -> assertThat(from)
                .startsWith("FROM mirror.gcr.io/")
                .containsPattern("@sha256:[0-9a-f]{64}"));
    }
```

- [ ] **Step 2: Run it and watch it fail.** CI tests command. Expected: the new test fails on the missing `TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX`.

- [ ] **Step 3: Change `ci.yml`.**
  - In the `platform` job and the `web-journey` job, add a job-level block right after `runs-on: ubuntu-latest` (if the job already has an `env:` block, add the key there instead):

```yaml
    env:
      # Docker Hub refuses GitHub's runners (401 since 2026-12-16); Testcontainers pulls through Google's mirror.
      TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/
```

  - In the `images` job's build-image command, extend the `spring-boot:build-image` line so it reads:

```bash
            ./platform/mvnw -B -f platform/pom.xml -pl $module -DskipTests spring-boot:build-image \
              -Dspring-boot.build-image.classifier=exec -Dspring-boot.build-image.imageName="$ref" \
              -Dspring-boot.build-image.builder=mirror.gcr.io/paketobuildpacks/builder-noble-java-tiny@sha256:ead07b167ab6e86955533bfc1f0900dbe138f2afd445e328808167cd3ba58efa \
              -Dspring-boot.build-image.runImage=mirror.gcr.io/paketobuildpacks/ubuntu-noble-run-tiny@sha256:3ce6d9122f214bcb9607645d47e6ee4a1e8ab9fabb921673227bccde7d25a590 \
              -Dspring-boot.build-image.trustBuilder=true
```

- [ ] **Step 4: Change `web/Dockerfile`.** Prefix both `FROM` images with `mirror.gcr.io/`, keeping tags and digests:
  - line 3: `FROM mirror.gcr.io/library/node:26.14.0-alpine@sha256:454d0b047f8c94058fee4e5c4c05c6ff84eb61989321c334cbb6f343f295a9eb AS build`
  - line 11: `FROM mirror.gcr.io/nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03`

- [ ] **Step 5: Run the CI tests and watch them pass.** CI tests command. Expected: all `CiWorkflowTest` tests pass (the DEC-PROTO prefix test included).

- [ ] **Step 6: Prove the mirror locally (D3).**
  - `DOCKER_HOST=... docker build -t comply-web:mirror-check web` → succeeds.
  - `DOCKER_HOST=... ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -am -DskipTests install`, then
    `DOCKER_HOST=... ./platform/mvnw -B -f platform/pom.xml -pl comply-ingestion -DskipTests spring-boot:build-image -Dspring-boot.build-image.classifier=exec -Dspring-boot.build-image.imageName=comply-ingestion:mirror-check` with the three builder flags from Step 3 → BUILD SUCCESS.
  - Remove both local images afterwards (`docker image rm comply-web:mirror-check comply-ingestion:mirror-check`). Never push them.
  - If the Maven install leaves changes under `platform/*/target` only, that is fine; nothing else may change.

- [ ] **Step 7: Commit.**

```bash
git add .github/workflows/ci.yml web/Dockerfile platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java
git commit -m "Pull CI's Docker Hub images through mirror.gcr.io, builder pinned by digest"
```

---

### Task 2: `images` hands its digests to a new `deploy-dev` job

**Files:**
- Modify: `.github/workflows/ci.yml` (`images` job; new `deploy-dev` job at the end of the file)
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java`

**Interfaces:**
- Consumes: the `images` job as Task 1 left it.
- Produces: `needs.images.outputs.api_digest|scan_worker_digest|ingestion_digest` (each `sha256:<64 hex>`); job `deploy-dev`.

- [ ] **Step 1: Write the failing test.** Add to `CiWorkflowTest`:

```java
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
        assertThat(api).isPositive();
        assertThat(worker).isGreaterThan(api);
        assertThat(ingestion).isGreaterThan(worker);
        assertThat(deploy).contains("set -euo pipefail")
                .doesNotContain("--async", "terraform", "prod", ":latest", "github.sha", "secrets.", "refs/heads/main");
    }
```

- [ ] **Step 2: Run it and watch it fail.** CI tests command. Expected: the new test fails (no `api_digest` output, no `deploy-dev` job).

- [ ] **Step 3: Give `images` its outputs.**
  - Add, after `runs-on: ubuntu-latest` in the `images` job:

```yaml
    outputs:
      api_digest: ${{ steps.build.outputs.api_digest }}
      scan_worker_digest: ${{ steps.build.outputs.scan_worker_digest }}
      ingestion_digest: ${{ steps.build.outputs.ingestion_digest }}
```

  - Give the "Build, push, sign and attest" step `id: build`.
  - In its loop, after the `cosign attest` line, add:

```bash
            key="${module#comply-}"
            echo "${key//-/_}_digest=$digest" >> "$GITHUB_OUTPUT"
```

  - Update the job's header comment to say it also hands the three digests to `deploy-dev`.

- [ ] **Step 4: Add `deploy-dev`** at the end of `ci.yml`:

```yaml

  deploy-dev:
    # implements: GCP-09, SEC-20, SEC-21
    # After every green push to platform, points dev's three workloads at the digests images just pushed and signed.
    # API first: its new revision runs the Flyway migrations and must be ready before the worker and ingestion move.
    # A revision that never becomes ready fails this job and Cloud Run keeps the previous one. Prod is never deployed
    # here. Needs the repository variables COMPLY_WIF_PROVIDER, COMPLY_DEPLOY_SA and COMPLY_REGISTRY, and the dev
    # environment's COMPLY_PROJECT and COMPLY_REGION.
    needs: [images, build, web, web-journey]
    if: github.event_name == 'push' && github.ref == 'refs/heads/platform'
    runs-on: ubuntu-latest
    environment: dev
    concurrency:
      group: deploy-dev
      cancel-in-progress: false
    permissions:
      contents: read
      id-token: write
    steps:
      - name: Authenticate to Google Cloud (workload identity federation)
        uses: google-github-actions/auth@v2
        with:
          workload_identity_provider: ${{ vars.COMPLY_WIF_PROVIDER }}
          service_account: ${{ vars.COMPLY_DEPLOY_SA }}

      - name: Set up gcloud
        uses: google-github-actions/setup-gcloud@v2

      - name: Deploy the new digests to dev
        env:
          REGISTRY: ${{ vars.COMPLY_REGISTRY }}
          PROJECT: ${{ vars.COMPLY_PROJECT }}
          REGION: ${{ vars.COMPLY_REGION }}
          API_DIGEST: ${{ needs.images.outputs.api_digest }}
          SCAN_WORKER_DIGEST: ${{ needs.images.outputs.scan_worker_digest }}
          INGESTION_DIGEST: ${{ needs.images.outputs.ingestion_digest }}
        run: |
          set -euo pipefail
          gcloud run services update comply-api --image="$REGISTRY/comply-api@$API_DIGEST" \
            --region="$REGION" --project="$PROJECT" --quiet
          gcloud run services update comply-scan-worker --image="$REGISTRY/comply-scan-worker@$SCAN_WORKER_DIGEST" \
            --region="$REGION" --project="$PROJECT" --quiet
          gcloud run jobs update comply-ingestion --image="$REGISTRY/comply-ingestion@$INGESTION_DIGEST" \
            --region="$REGION" --project="$PROJECT" --quiet
```

- [ ] **Step 5: Run the module tests.** Module tests command. Expected: BUILD SUCCESS; all `CiWorkflowTest` tests pass, including the DEC-PROTO prefix test and `PRE05_noWorkflowRunsTerraformPlanApplyImportOrDestroy`.

- [ ] **Step 6: Commit.**

```bash
git add .github/workflows/ci.yml platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java
git commit -m "Deploy dev by digest after every green platform push"
```

---

### Task 3: `ops/dev/live_images.py` prints dev's live digests as tfvars lines

**Files:**
- Create: `ops/dev/live_images.py`
- Create: `ops/dev/test_live_images.py`
- Create: `ops/dev/README.md`

**Interfaces:**
- Produces: `python3 -I ops/dev/live_images.py --project <id> --region <region>` → three lines on stdout,
  `api_image = "<ref>"`, `scan_worker_image = "<ref>"`, `ingestion_image = "<ref>"`; exit 1 with a message on stderr if
  any reference lacks `@sha256:<64 hex>`.

- [ ] **Step 1: Write the failing tests.** Create `ops/dev/test_live_images.py`:

```python
import unittest

import live_images

API = "us-central1-docker.pkg.dev/p/comply/comply-api@sha256:" + "a" * 64
WORKER = "us-central1-docker.pkg.dev/p/comply/comply-scan-worker@sha256:" + "b" * 64
INGESTION = "us-central1-docker.pkg.dev/p/comply/comply-ingestion@sha256:" + "c" * 64


def service(image):
    return {"kind": "Service", "spec": {"template": {"spec": {"containers": [{"image": image}]}}}}


def job(image):
    return {"kind": "Job", "spec": {"template": {"spec": {"template": {"spec": {"containers": [{"image": image}]}}}}}}


class LiveImagesTest(unittest.TestCase):
    def describe(self, images):
        calls = []

        def fake(kind, name, project, region):
            calls.append((kind, name, project, region))
            return images[name]

        return fake, calls

    def test_prints_the_three_tfvars_lines_in_terraform_order(self):
        fake, calls = self.describe({"comply-api": service(API), "comply-scan-worker": service(WORKER),
                                     "comply-ingestion": job(INGESTION)})

        lines = live_images.tfvars_lines("p", "us-central1", fake)

        self.assertEqual(lines, [f'api_image = "{API}"', f'scan_worker_image = "{WORKER}"',
                                 f'ingestion_image = "{INGESTION}"'])
        self.assertEqual(calls, [("services", "comply-api", "p", "us-central1"),
                                 ("services", "comply-scan-worker", "p", "us-central1"),
                                 ("jobs", "comply-ingestion", "p", "us-central1")])

    def test_refuses_an_image_that_is_not_pinned_by_digest(self):
        fake, _ = self.describe({"comply-api": service("us-central1-docker.pkg.dev/p/comply/comply-api:abc123"),
                                 "comply-scan-worker": service(WORKER), "comply-ingestion": job(INGESTION)})

        with self.assertRaisesRegex(live_images.NotPinned, "comply-api"):
            live_images.tfvars_lines("p", "us-central1", fake)

    def test_gcloud_command_reads_only(self):
        self.assertEqual(live_images.describe_command("jobs", "comply-ingestion", "p", "us-central1"),
                         ["gcloud", "run", "jobs", "describe", "comply-ingestion", "--project=p",
                          "--region=us-central1", "--format=json"])


if __name__ == "__main__":
    unittest.main()
```

- [ ] **Step 2: Run them and watch them fail.** Python tests command. Expected: `ModuleNotFoundError: No module named 'live_images'`.

- [ ] **Step 3: Write the script.** Create `ops/dev/live_images.py`:

```python
"""Print the images dev's Cloud Run workloads run now, as Terraform tfvars lines.

CI's deploy-dev job moves dev to each green platform push by digest, so dev's tfvars fall behind. Paste this output
into the dev tfvars before any dev Terraform plan, or the plan would roll the images back. Reads only.

    python3 -I ops/dev/live_images.py --project comply-dev-p5b --region us-central1
"""
import argparse
import json
import re
import subprocess
import sys

PINNED = re.compile(r"@sha256:[0-9a-f]{64}$")

# (tfvars variable, gcloud run resource kind, workload name), in the order the dev tfvars list them.
WORKLOADS = (
    ("api_image", "services", "comply-api"),
    ("scan_worker_image", "services", "comply-scan-worker"),
    ("ingestion_image", "jobs", "comply-ingestion"),
)


class NotPinned(Exception):
    pass


def describe_command(kind, name, project, region):
    return ["gcloud", "run", kind, "describe", name, f"--project={project}", f"--region={region}", "--format=json"]


def gcloud_describe(kind, name, project, region):
    out = subprocess.run(describe_command(kind, name, project, region), check=True, capture_output=True, text=True)
    return json.loads(out.stdout)


def image_of(kind, described):
    template = described["spec"]["template"]
    if kind == "jobs":
        template = template["spec"]["template"]
    return template["spec"]["containers"][0]["image"]


def tfvars_lines(project, region, describe=gcloud_describe):
    lines = []
    for variable, kind, name in WORKLOADS:
        image = image_of(kind, describe(kind, name, project, region))
        if not PINNED.search(image):
            raise NotPinned(f"{name} runs {image}, which is not pinned by digest")
        lines.append(f'{variable} = "{image}"')
    return lines


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--project", required=True)
    parser.add_argument("--region", required=True)
    args = parser.parse_args(argv)
    try:
        lines = tfvars_lines(args.project, args.region)
    except NotPinned as error:
        print(error, file=sys.stderr)
        return 1
    print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main())
```

- [ ] **Step 4: Run the tests and watch them pass.** Python tests command. Expected: `Ran 3 tests ... OK`.

- [ ] **Step 5: Write `ops/dev/README.md`:**

```markdown
# Dev scripts

Small Python 3 scripts (standard library only) for dev. Run each with `python3 -I`. They are not part of the Maven
build or CI.

| Script | Purpose |
|---|---|
| `live_images.py` | Prints the images dev's `comply-api`, `comply-scan-worker` and `comply-ingestion` run now, as dev tfvars lines. Run it, and paste its output into the dev tfvars, before any dev Terraform plan (CI's `deploy-dev` job moves dev ahead of Terraform). It calls `gcloud run ... describe` only, so it needs a `gcloud` login and the human's go-ahead like any GCP call. |

Offline tests: `python3 -I -m unittest discover -s ops/dev -p 'test_*.py'`.
```

- [ ] **Step 6: Commit.**

```bash
git add ops/dev/live_images.py ops/dev/test_live_images.py ops/dev/README.md
git commit -m "Add a read-only script that prints dev's live image digests as tfvars lines"
```

---

### Task 4: ADR-015 and the runbook

**Files:**
- Create: `docs/adr/ADR-015-automatic-dev-deploy.md`
- Modify: `docs/runbooks/operations.md`, section "## Platform deploy branch"

- [ ] **Step 1: Read** `docs/adr/ADR-014-platform-deploy-branch.md` for the format, and the runbook section "## Platform deploy branch".

- [ ] **Step 2: Write ADR-015** in ADR-014's format:
  - Status: `Accepted (Gate A, human, 2026-12-16, "Approve")`. Requirements: GCP-09, SEC-20, SEC-21. Extends ADR-014.
  - **Context:** spec §Context (Terraform owns images; `comply-deploy` already may deploy revisions; the API migrates on start; the Docker Hub 401s).
  - **Options:** A `gcloud` job (chosen); B Terraform in CI (needs state, wide roles, tfvars and the Firebase key as secrets, and would apply unapproved dev changes); C Cloud Deploy (more than dev-only needs).
  - **Decision:** spec D1–D8, one line each.
  - **Consequences:** spec §Consequences, plus: CI depends on `mirror.gcr.io` for Docker Hub images; the builder and run image are pinned and need deliberate bumps.

- [ ] **Step 3: Update the runbook section "## Platform deploy branch":**
  - Replace the sentence that Cloud Run deploys stay manual with: a green push to `platform` now deploys dev's `comply-api`, then `comply-scan-worker`, then the `comply-ingestion` job, by digest, through the `deploy-dev` job (environment `dev`); prod stays a manual, approved Terraform apply; `comply-web` and the bootstrap image stay manual.
  - Add "Seeing a deploy": GitHub → Environments → `dev`, and the Cloud Run revisions list.
  - Add "Rolling back dev": `gcloud run services update-traffic <service> --to-revisions=<previous revision>=100 --region=<region> --project=<project>` (with approval), or push a fix.
  - Add "Before any dev Terraform plan": run `python3 -I ops/dev/live_images.py --project <project> --region <region>` and paste its three lines into the dev tfvars; a plan that changes these three images means this step was missed.
  - Add "Docker Hub images": CI pulls them through `mirror.gcr.io` (Testcontainers prefix, `web/Dockerfile`, the pinned buildpack builder and run image); bumping the builder means updating both digests in `ci.yml` and `CiWorkflowTest`.
  - Update the rollout steps list: 1. create the GitHub environment `dev` with `COMPLY_PROJECT` and `COMPLY_REGION`; 2. push `platform`; 3. watch `deploy-dev`.

- [ ] **Step 4: Run the module tests.** Module tests command. Expected: BUILD SUCCESS (`RepositoryHygieneTest` and the traceability checks read docs).

- [ ] **Step 5: Commit.**

```bash
git add docs/adr/ADR-015-automatic-dev-deploy.md docs/runbooks/operations.md
git commit -m "Document the automatic dev deploy and the Docker Hub mirror (runbook, ADR-015)"
```

---

### Final-review fix wave (amendment, human-approved 2026-12-16, "Yes then move it forward")

The final review (26e59e2..c8ff396) found three Important issues and two Minor ones worth fixing before the push. One fix
dispatch, one scoped re-review.

**Files:** `.github/workflows/ci.yml`, `CiWorkflowTest.java`, `docs/runbooks/operations.md`, `docs/adr/ADR-015-automatic-dev-deploy.md`.

1. **F1 (Important): Docker 29 refuses the buildpack client.** GitHub's ubuntu-24.04 runners run Docker 29.1.x since
   2026-02-09; Docker 29's minimum API is 1.40, and spring-boot-maven-plugin 3.5.6's image builder speaks 1.24. Add this
   step to `images`, before "Log in to Artifact Registry" (Docker's documented v29 escape hatch; no dependency change):

```yaml
      - name: Let the buildpack client reach Docker 29
        # Docker 29 refuses API versions below 1.40; spring-boot-maven-plugin 3.5.6's image builder speaks 1.24.
        # Lowering the daemon's minimum is Docker's documented escape hatch until Spring Boot moves to 3.5.8 or later.
        run: |
          set -euo pipefail
          sudo mkdir -p /etc/docker
          if sudo test -s /etc/docker/daemon.json; then config="$(sudo cat /etc/docker/daemon.json)"; else config='{}'; fi
          echo "$config" | jq '. + {"min-api-version": "1.24"}' | sudo tee /etc/docker/daemon.json > /dev/null
          sudo systemctl restart docker
          docker version
```

2. **F2 (Important): an older run must not deploy over a newer one.** Make the first step of `deploy-dev`:

```yaml
      - name: Deploy only the head of platform
        id: head
        # A slower or re-run older workflow must not move dev back onto a schema a newer push already migrated.
        env:
          GH_TOKEN: ${{ github.token }}
        run: |
          set -euo pipefail
          head="$(gh api "repos/${{ github.repository }}/commits/platform" --jq .sha)"
          if [ "$head" = "${{ github.sha }}" ]; then
            echo "current=true" >> "$GITHUB_OUTPUT"
          else
            echo "current=false" >> "$GITHUB_OUTPUT"
            echo "::notice::Not deploying: ${{ github.sha }} is no longer the head of platform ($head)."
          fi
```

   and give each later step (auth, setup-gcloud, deploy) `if: steps.head.outputs.current == 'true'`. No new
   permission is needed (`contents: read` covers the commits API).

3. **F3 (Important, docs): rollback must not pin traffic.** In the runbook, replace the `update-traffic --to-revisions`
   rollback with: roll back by redeploying the previous digest (`gcloud run services update <service> --image=<registry>/<service>@<previous digest>`,
   `gcloud run jobs update comply-ingestion --image=...` for ingestion), with approval; if traffic was ever pinned with
   `update-traffic`, run `gcloud run services update-traffic <service> --to-latest` afterwards or later deploys get 0% traffic.
   Add: a rollback does not undo migrations the newer API ran; the older code must tolerate the newer schema. Also say
   only the newest push to `platform` deploys (F2).

4. **F4 (Minor): no empty settings.** In the deploy step, right after `set -euo pipefail`:
   `: "${REGISTRY:?COMPLY_REGISTRY is not set}" "${PROJECT:?COMPLY_PROJECT is not set}" "${REGION:?COMPLY_REGION is not set}"`

5. **F5 (Minor, docs): Terraform noise.** In the runbook's "Before any dev Terraform plan", add that after a `gcloud`
   deploy the plan may also show `client`/`client_version` changes on the services; those are expected, image changes are not.

**ADR-015:** update the Docker 29 caveat in Consequences (now mitigated in CI by the `min-api-version` step; the
real fix is a Spring Boot bump to 3.5.8 or later) and add the head-of-branch rule to the Decision.

**Tests (`CiWorkflowTest`):**
- `GCP09_ciPullsEveryDockerHubImageThroughTheGoogleMirrorPinnedByDigest`: assert `images` contains
  `"min-api-version": "1.24"` and `sudo systemctl restart docker`, and that the step comes before `spring-boot:build-image`.
- `GCP09_SEC20_SEC21_greenPlatformPushesDeployDevByDigestApiFirst`:
  - assert `commits/platform`, `GH_TOKEN: ${{ github.token }}`, `id: head`, and `if: steps.head.outputs.current == 'true'`
    exactly three times; the head step comes before `google-github-actions/auth@v2`;
  - assert the three `:?` guards;
  - replace `doesNotContain(... "github.sha" ...)` with `doesNotContain(":${{ github.sha }}")` (the head check
    legitimately reads `github.sha`; tags by commit stay forbidden);
  - make the prod check case-insensitive: `assertThat(deploy.toLowerCase()).doesNotContain("prod")`, after rewording the
    job's header comment if it says "Prod" (e.g. "Never deploys any environment but dev.").

**Verify:** CI tests, then module tests; `ruby -ryaml -e 'YAML.load_file(".github/workflows/ci.yml")'` parses.
**Commit:** `Make dev deploys reach Docker 29, deploy only the head, and roll back without pinning traffic`.

---

## After the tasks

1. Final whole-branch review over `36264b2..HEAD`.
2. Fast-forward the local `platform` branch to the final commit (D5).
3. Stop. Rollout, each step with its own approval: (1) GitHub environment `dev` and its two variables; (2) push `platform`; (3) watch CI, including the first `deploy-dev`.
