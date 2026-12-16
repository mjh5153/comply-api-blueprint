# Platform deploy branch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- The platform's CI runs only for the `platform` branch. Only a push to `platform` builds, pushes, signs and attests the images.
- GCP's workload identity trusts only `refs/heads/platform`.
- `main` and Render are never touched.
- Nothing leaves this machine: no push, no `terraform plan` or `apply`, no `gcloud`.

**Architecture:**
- `.github/workflows/ci.yml`:
  - the triggers become `[platform]`;
  - the `images` job's condition names `refs/heads/platform`.
- `infra/terraform/modules/wif-github/main.tf`: the provider's `attribute_condition` names `refs/heads/platform`.
- `CiWorkflowTest` and `InfraPolicyTest` pin the new values. The DEC-PROTO prefix test leaves out the trigger block (D1).
- Docs:
  - `docs/runbooks/operations.md` gains a "Platform deploy branch" section;
  - new `docs/adr/ADR-014-platform-deploy-branch.md`.

**Tech Stack:**
- Java 21, JUnit 5 with AssertJ, in `comply-traceability-check`. No dependency changes.
- Terraform with the provider already locked in the env directories (no upgrade).

**Specs:**
- This work: `docs/superpowers/specs/2026-12-15-platform-deploy-branch-design.md`, approved at Gate A on 2026-12-15 ("Approve", on 8fc9d51).
- Context: ADR-001 (side-by-side platform reactor); DEC-PROTO in `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`.

**Status:** Gate B approved 2026-12-15 ("Approve gate b", on c71ab20). Executing.

## Decisions for Gate B

1. **D1: the DEC-PROTO workflow prefix test leaves out the trigger block (departure from spec D5's "the check stays").**
   - `CiWorkflowTest.DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile` asserts that `origin/main`'s `ci.yml` is an exact prefix of the current file.
   - The trigger block sits at the top of that prefix (`branches: [main, master]`). Changing the triggers, as spec D3 requires, would therefore break the test.
   - The fix: the test compares both files with their top-level `on:` block removed. The exact-equality check of the `build` job stays unchanged.
   - A new test pins the trigger block exactly, so it cannot drift.
   - Side effect: on a push to `platform`, the merge-base with `origin/main` is no longer HEAD, so the prefix test is no longer vacuous in CI.
2. **D2: the new trigger test carries `@Tag("DEC-PROTO")`.** It guards the separation from `main`, and no new requirement ID is added.
3. **D3: the local `platform` branch is created after the final review**, at the final commit of this plan. It is never pushed by this plan.
   - The name clashes with the `platform/` directory, so git commands name it as `refs/heads/platform` or put `--` before paths.
   - The runbook says the same.

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.** New test methods start with the ID without hyphens and carry one `@Tag` per ID, as the existing tests do.
- **Exact values:**
  - triggers: `branches: [platform]` under both `push:` and `pull_request:`;
  - image job condition: `if: github.event_name == 'push' && github.ref == 'refs/heads/platform'`;
  - WIF condition: `assertion.ref == \"refs/heads/platform\"`.
- **Unchanged:** `-Dcomply.prototype.base-ref=origin/main` in `ci.yml`, and the `origin/main` defaults in `CiWorkflowTest` and `PrototypeIsolationTest`.
- **Terraform style:** `terraform fmt` clean. No provider or lock-file change.
- **No dependency changes:** no `pom.xml` changes.

### Safety

- **Cloud.** No `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no image push, no deploy.
  - `terraform validate` runs only in a scratch copy, with `-backend=false` and the existing provider cache.
  - It never runs in `infra/terraform/env/*` itself, whose `.terraform.lock.hcl` files hold the user's uncommitted changes.
- **Git.**
  - No push.
  - No change to `main` or to the main checkout.
  - Stage by explicit path; no amend, rebase or squash.
  - No attribution lines in commit messages.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched.

### Commands

- Narrow tests: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='<Class>' -Dsurefire.failIfNoSpecifiedTests=false`
- Module tests: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dcomply.phase=RGW-5`
- Terraform:
  1. Copy `infra/terraform` to `<scratchpad>/pdb-tf` (excluding `.terraform` directories).
  2. For each of `dev` and `prod`: `terraform -chdir=<scratchpad>/pdb-tf/env/<env> init -backend=false -input=false -plugin-dir=/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/infra/terraform/env/<env>/.terraform/providers`, then `terraform -chdir=<scratchpad>/pdb-tf/env/<env> validate -no-color`.
  3. `terraform fmt -recursive -check infra/terraform`. It reads only and prints nothing when clean.

---

### Task 1: CI runs only for `platform`

**Files:**
- Modify: `.github/workflows/ci.yml:3-7`, `:106`, `:110`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java`

**Interfaces:**
- Produces: `CiWorkflowTest.triggers(String)` and `CiWorkflowTest.withoutTriggers(String)`, package-private static helpers.

- [ ] **Step 1: Add the trigger helpers.** Add them below `job(...)` in `CiWorkflowTest`:

```java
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
```

- [ ] **Step 2: Make the DEC-PROTO prefix test leave out the triggers (D1).**
  - Replace the Javadoc and the first assertion of `DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile` as shown below.
  - Leave the `build` job assertion unchanged.

```java
    /**
     * Guards branches and pull requests: the prototype part of the workflow (everything the base already had) must be
     * an exact prefix of the current file, so lines are only appended. The trigger block is left out of the comparison:
     * the platform copy runs only for the platform branch, and {@link #DECPROTO_ciRunsOnlyForThePlatformBranch()} pins
     * it. On a push to platform the merge-base with main is not HEAD, so this test is not vacuous there.
     */
```

```java
        assertThat(withoutTriggers(current)).startsWith(withoutTriggers(baseWorkflow));
```

- [ ] **Step 3: Write the failing tests.**
  - Add the trigger test below the DEC-PROTO prefix test.
  - Rename the images test, and change its condition line to `refs/heads/platform`.

```java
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
```

  - In `SEC22_imagesAreBuiltOnMainOnlyTaggedByCommitSignedKeylesslyAndCarryTheSbom`:
    - rename the method to `SEC22_imagesAreBuiltOnPlatformOnlyTaggedByCommitSignedKeylesslyAndCarryTheSbom`;
    - replace `"if: github.event_name == 'push' && github.ref == 'refs/heads/main'",` with:

```java
                "if: github.event_name == 'push' && github.ref == 'refs/heads/platform'",
```

  - After the existing `assertThat(images).doesNotContain("secrets.");` add:

```java
        assertThat(images).doesNotContain("refs/heads/main");
```

- [ ] **Step 4: Run them to see the right failures.**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='CiWorkflowTest' -Dsurefire.failIfNoSpecifiedTests=false`

Expected:
- `DECPROTO_ciRunsOnlyForThePlatformBranch` and `SEC22_imagesAreBuiltOnPlatformOnly…` fail. The first shows `branches: [main, master]`; the second is missing `refs/heads/platform`.
- `DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile` passes.

- [ ] **Step 5: Change the workflow.** In `.github/workflows/ci.yml`, lines 3–7 become:

```yaml
on:
  push:
    branches: [platform]
  pull_request:
    branches: [platform]
```

  Line 106 becomes:

```yaml
    # Builds the three service images on platform only, tags them with the commit, signs them keylessly by digest and
```

  Line 110 becomes:

```yaml
    if: github.event_name == 'push' && github.ref == 'refs/heads/platform'
```

- [ ] **Step 6: Run the tests to see them pass.**

Run: the same command as Step 4.

Expected: every `CiWorkflowTest` test passes, including `DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile`.

Then confirm the prefix test still guards something:
1. Temporarily add a line `# probe` right after `jobs:` in `ci.yml`.
2. Run `CiWorkflowTest`. Expected: the prefix test fails.
3. Remove the probe and re-run. Expected: all tests pass.
4. Run `git diff --stat .github/workflows/ci.yml`. Expected: 4 lines changed.

- [ ] **Step 7: Commit.**

```bash
git add .github/workflows/ci.yml platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java
git commit -m "Run the platform CI and publish images only for the platform branch"
```

---

### Task 2: GCP trusts only `refs/heads/platform`

**Files:**
- Modify: `infra/terraform/modules/wif-github/main.tf:40`
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java:443`

- [ ] **Step 1: Write the failing test.** In `GCP08_SEC20_infrastructureHoldsNoCredentialsAndCiUsesWorkloadIdentityFederation`, replace

```java
                .contains("assertion.ref == \\\"refs/heads/main\\\"");
```

with

```java
                .contains("assertion.ref == \\\"refs/heads/platform\\\"")
                .doesNotContain("refs/heads/main");
```

- [ ] **Step 2: Run it to see it fail.**

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest='InfraPolicyTest' -Dsurefire.failIfNoSpecifiedTests=false`

Expected: `GCP08_SEC20_…` fails, missing `refs/heads/platform`. All other tests pass.

- [ ] **Step 3: Change the module.** Line 40 of `infra/terraform/modules/wif-github/main.tf` becomes:

```hcl
  attribute_condition = "assertion.repository == \"${var.github_repository}\" && assertion.ref == \"refs/heads/platform\""
```

- [ ] **Step 4: Run the test and the Terraform checks.**
  - Run the Step 2 command. Expected: all `InfraPolicyTest` tests pass.
  - Run the Terraform commands from Global Constraints. Expected: `Success! The configuration is valid.` for `dev` and `prod`, and `fmt` prints nothing.

- [ ] **Step 5: Commit.**

```bash
git add infra/terraform/modules/wif-github/main.tf platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
git commit -m "Trust only the platform branch for GitHub workload identity"
```

---

### Task 3: Runbook section and ADR-014

**Files:**
- Modify: `docs/runbooks/operations.md`. The new section goes before `## First deployment`.
- Create: `docs/adr/ADR-014-platform-deploy-branch.md`

- [ ] **Step 1: Add the runbook section.** Insert this before the `## First deployment` heading:

````markdown
## Platform deploy branch

The platform never merges into `main`. `main` feeds Render (`render.yaml` deploys `branch: main`, and the root
`Dockerfile` builds only the prototype). The platform lives on its own branch, `platform` (ADR-014).

- Work happens on other branches and merges into `platform` through pull requests. A pull request into `platform`
  runs every CI job except `images`.
- A push to `platform` runs the full CI, then the `images` job. It builds `comply-api`, `comply-scan-worker` and
  `comply-ingestion`, tags them with the commit, pushes them to `COMPLY_REGISTRY`, signs them keylessly and attests
  the SBOM. It does not deploy.
- GCP accepts CI sign-ins only from `refs/heads/platform` (`infra/terraform/modules/wif-github`).
- Deploying to Cloud Run stays a manual Terraform apply of the image variables (`api_image`, `scan_worker_image`,
  `ingestion_image`, `bootstrap_image`, `web_image`), each with approval.
- The branch name matches the `platform/` directory. In git commands, name the branch as `refs/heads/platform`, or put
  `--` before any path.

First rollout, each step approved on its own:

1. `terraform plan`, then `terraform apply`, in `infra/terraform/env/dev`, for the changed trust condition.
2. Set the repository variables `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY` from the Terraform
   outputs.
3. Push `platform` to `origin`.
4. Watch the CI run through the `images` job. Until step 1 is applied, `images` fails at GCP sign-in.
````

- [ ] **Step 2: Write the ADR.** Create `docs/adr/ADR-014-platform-deploy-branch.md`:

```markdown
# ADR-014: Deploy the platform from its own branch

- Status: Accepted (Gate A, human, 2026-12-15, "Approve")
- Requirements: DEC-PROTO, SEC-20, SEC-22

## Context
ADR-001 puts the platform beside the prototype in one tree. `main` feeds Render: `render.yaml` deploys `branch: main`
and the root `Dockerfile` builds only the prototype. The platform's images were gated to pushes to `main`, and GCP's
workload identity trusted only `refs/heads/main`, so publishing images meant merging the platform into `main`.

## Options
1. **Merge into `main`.** One line of history, but every platform change rides along with the Render deploy line.
2. **A long-lived `platform` branch** that runs the platform CI and publishes the images. `main` and Render stay as
   they are.
3. **A separate repository.** Full separation, but the prototype and the DEC-PROTO checks would be split away.

## Decision
Option 2. The platform CI runs only for `platform` (pushes and pull requests). Only a push to `platform` builds,
pushes, signs and attests the images. GCP's workload identity trusts only `refs/heads/platform`. `main` keeps its own
`ci.yml` with only the prototype `build` job.

## Consequences
The DEC-PROTO checks still compare against `origin/main`; the workflow prefix check leaves out the trigger block. The
trust change needs an approved `terraform apply` before the first image push. Cloud Run deploys stay manual Terraform
applies.
```

- [ ] **Step 3: Run the module tests.** This covers the traceability rules over docs.

Run: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dcomply.phase=RGW-5`

Expected: BUILD SUCCESS, 0 failures.

- [ ] **Step 4: Commit.**

```bash
git add docs/runbooks/operations.md docs/adr/ADR-014-platform-deploy-branch.md
git commit -m "Document the platform deploy branch (runbook, ADR-014)"
```

---

## After the final review

1. Full check:
   - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-5`;
   - the Terraform commands.
2. Confirm that the main checkout's `main` still equals `origin/main`:
   - `git -C /Users/mickeyjoelhess/projects/comply-api-blueprint rev-parse refs/heads/main`;
   - `git -C /Users/mickeyjoelhess/projects/comply-api-blueprint rev-parse refs/remotes/origin/main`.
   Both must print `0709258…`.
3. Create the branch locally: `git branch platform <final commit>` (D3). Check it with `git rev-parse refs/heads/platform`.
4. Stop. The rollout steps in the runbook each wait for the human's approval.
