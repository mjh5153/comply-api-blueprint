# Platform deploy branch: design

Date: 2026-12-15. Branch: `worktree-comply-crawler-normalizer-scan`, base `6130f76`.

## Goal

The Comply platform never merges into `main`. `main` feeds Render (`render.yaml` deploys `branch: main`, and the
root `Dockerfile` builds only the root API). The platform gets its own long-lived branch, `platform`. A push to it
runs the full platform CI and builds, pushes, signs and attests the GCP images. Nothing on `main` changes, and
nothing on `main` can publish platform images.

## Decisions

| # | Decision |
|---|----------|
| D1 | A new branch, `platform`, is the deploy line. It is created locally at the commit that ends this work. Working branches merge into it through pull requests. |
| D2 | GCP's workload identity trusts only `refs/heads/platform`. `refs/heads/main` loses that trust. |
| D3 | The platform copy of `ci.yml` triggers only on pushes to `platform` and on pull requests into `platform`. `main`'s own `ci.yml` stays as it is, with only the `build` job. |
| D4 | Approach A: edit `ci.yml` and the `wif-github` module in place. No second workflow and no new Terraform variable. |
| D5 | The prototype `build` job and the DEC-PROTO isolation check stay. The check still compares against `origin/main` (`-Dcomply.prototype.base-ref=origin/main`), because `main` is what Render deploys. |

## Changes

### 1. `.github/workflows/ci.yml`

- `on.push.branches` and `on.pull_request.branches` become `[platform]`, replacing `[main, master]`.
- The `images` job condition becomes
  `if: github.event_name == 'push' && github.ref == 'refs/heads/platform'`.
- The comment above the `images` job says "on platform only", not "on main only".
- Nothing else changes, including the `-Dcomply.prototype.base-ref=origin/main` argument.

### 2. `infra/terraform/modules/wif-github/main.tf`

The provider's `attribute_condition` becomes:

```
assertion.repository == "${var.github_repository}" && assertion.ref == "refs/heads/platform"
```

### 3. Tests (`platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/`)

- `CiWorkflowTest`:
  - asserts the new `images` condition line, with `refs/heads/platform`;
  - adds a check that both triggers list `platform` and no other branch;
  - the comment about merge-base on a push to main is reworded for `platform`. The `origin/main` base-ref
    default stays.
- `InfraPolicyTest`:
  - asserts `assertion.ref == \"refs/heads/platform\"`;
  - adds a check that `refs/heads/main` does not appear in the `wif-github` module.
- Each test is first changed to fail against the current files, then the files are changed to make it pass.

### 4. Docs

- Add a section "Platform deploy branch" to `docs/runbooks/operations.md`. It covers:
  - what publishes images (a push to `platform`);
  - that `main` and Render are never touched;
  - the rollout steps below.
- Add `docs/adr/ADR-014-platform-deploy-branch.md`, in the format of the existing ADRs, recording D1–D3. It
  extends ADR-001 (side-by-side platform reactor): the platform lives beside the prototype in the tree, and now
  also on its own branch.

## Rollout

The rollout happens after the implementation is reviewed. Each step needs the user's separate approval, and
none is part of the implementation plan's automatic work.

1. `terraform plan`, then `terraform apply`, in `infra/terraform/env/dev`, for the changed trust condition only.
2. The user sets the repository variables `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY` from
   the Terraform outputs. None are set today.
3. Push `platform` to `origin`. This is the first push of this work.
4. Watch the CI run on `platform` through the `images` job.

Until step 1 is applied, the `images` job on `platform` fails at GCP sign-in. The jobs before it still run.
Deploying to Cloud Run stays a manual Terraform apply of the image variables (`api_image`, `scan_worker_image`,
`ingestion_image`, `bootstrap_image`, `web_image`), as it is now.

## Verification

- `CiWorkflowTest`, `InfraPolicyTest`, `PrototypeIsolationTest` and the rest of `comply-traceability-check` pass.
- `terraform fmt -check` and `terraform validate` pass with no backend.
- `git -C <main checkout> rev-parse main` still equals `origin/main` (`0709258`).

## Out of scope

- Branch protection rules on `platform`.
- Automatic Cloud Run deploys from CI.
- Any change to `main`, `render.yaml`, the root `Dockerfile`, the root `pom.xml` or `src/`.
