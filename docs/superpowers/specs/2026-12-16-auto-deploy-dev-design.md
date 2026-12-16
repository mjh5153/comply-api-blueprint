# Automatic dev deploy: design

Date: 2026-12-16. Branch: `worktree-comply-crawler-normalizer-scan`, base `26e59e2` (= `origin/platform`).

## Goal

After every green push to `platform`, dev runs the images that push built. A new CI job, `deploy-dev`, points dev's
three Cloud Run workloads at the digests the `images` job just pushed and signed. Prod stays a manual, approved
Terraform apply. Nothing on `main` changes.

## Context

- Terraform manages every Cloud Run service and job, and pins each image by digest through `api_image`,
  `scan_worker_image`, `ingestion_image`, `web_image` and `bootstrap_image`. The dev tfvars live outside the repo.
- CI signs in to GCP through workload identity federation as `comply-deploy`, which holds `roles/run.developer` and
  `roles/iam.serviceAccountUser` on the `api`, `ingestion`, `scan` and `web` runtime accounts
  (`infra/terraform/modules/iam/main.tf`: "may deploy revisions that run as the runtime accounts, and nothing else").
- The `images` job builds, pushes, signs and attests `comply-api`, `comply-scan-worker` and `comply-ingestion`. It
  does not build `comply-web` or the bootstrap image.
- `comply-api` runs Flyway when it starts (as `COMPLY_MIGRATOR_USER`); the worker and ingestion have Flyway off. A new
  API revision therefore migrates the schema before it becomes ready. This is today's behaviour for manual deploys too.
- The runbook's manual upgrade path already uses `gcloud run services update` and ends with "plan and apply with the
  new digests so Terraform matches".

## Decisions

| # | Decision |
|---|----------|
| D1 | Dev only (human, 2026-12-16, "Dev only"). Prod is not deployed by CI. |
| D2 | Approach A (human, 2026-12-16, "A"): a `deploy-dev` job that uses `gcloud`, not Terraform in CI and not Cloud Deploy. |
| D3 | `images` publishes the three digests as job outputs; `deploy-dev` deploys by digest only, never by tag. |
| D4 | `deploy-dev` needs `images`, `build`, `web` and `web-journey`, so it runs only when every CI job is green. |
| D5 | Order: `comply-api` (waits until ready; migrates the schema), then `comply-scan-worker`, then the `comply-ingestion` job's image. The first failure stops the job. |
| D6 | No new GCP grants and no Terraform change. Terraform keeps owning the images; the drift this creates is handled by `ops/dev/live_images.py` and a runbook rule (§4). |
| D7 | A GitHub Environment `dev` holds two new variables, `COMPLY_PROJECT` and `COMPLY_REGION`, and records each deploy. |
| D8 | Amendment (human, 2026-12-16, "google mirror"): CI pulls every Docker Hub image through Google's mirror, `mirror.gcr.io`, with no credentials (§7). Without it no CI run can go green, so `deploy-dev` could never run. |

## Changes

### 1. `images` job: digest outputs

- The job declares `outputs: api_digest, scan_worker_digest, ingestion_digest`, each from a step output.
- The existing loop writes `<key>=<sha256:...>` to `$GITHUB_OUTPUT` for each module, using the same `digest` value it
  signs. Nothing else in the job changes.

### 2. New `deploy-dev` job

```yaml
  deploy-dev:
    # implements: GCP-09, SEC-20, SEC-21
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
```

Steps:

1. `google-github-actions/auth@v2` with `vars.COMPLY_WIF_PROVIDER` and `vars.COMPLY_DEPLOY_SA` (as `images` does).
2. `google-github-actions/setup-gcloud@v2`.
3. Deploy, with `set -euo pipefail`, `REGISTRY=vars.COMPLY_REGISTRY`, `PROJECT=vars.COMPLY_PROJECT`,
   `REGION=vars.COMPLY_REGION`, and the digests from `needs.images.outputs`:
   - `gcloud run services update comply-api --image="$REGISTRY/comply-api@$API_DIGEST" --region="$REGION" --project="$PROJECT" --quiet`
   - `gcloud run services update comply-scan-worker --image="$REGISTRY/comply-scan-worker@$SCAN_WORKER_DIGEST" ...`
   - `gcloud run jobs update comply-ingestion --image="$REGISTRY/comply-ingestion@$INGESTION_DIGEST" ...`

`gcloud run services update` waits for the new revision to become ready and fails if it does not; Cloud Run then
keeps serving the previous revision. No `--async`. `jobs update` changes only the image; the Cloud Scheduler job
still decides when ingestion runs. Only the image changes: environment, scaling and secrets stay as Terraform set
them.

### 3. Settings

- GitHub Environment `dev`, with variables `COMPLY_PROJECT` = `comply-dev-p5b` and `COMPLY_REGION` = `us-central1`.
  No required reviewers (dev deploys automatically). No secrets.
- The repository variables `COMPLY_WIF_PROVIDER`, `COMPLY_DEPLOY_SA` and `COMPLY_REGISTRY` are unchanged.

### 4. Keeping Terraform in step

- New `ops/dev/live_images.py` (Python 3, standard library only, run with `python3 -I`, like `ops/p5b`): given
  `--project` and `--region`, it runs `gcloud run services describe` for `comply-api` and `comply-scan-worker` and
  `gcloud run jobs describe` for `comply-ingestion` (each with `--format=json`), and prints three tfvars lines:
  `api_image = "..."`, `scan_worker_image = "..."`, `ingestion_image = "..."`. It reads only, and exits non-zero if
  any image is not pinned by `@sha256:` digest. Running it is a GCP read and needs the human's go-ahead, like any
  `gcloud` call.
- The runbook rule: before any dev Terraform plan, run the script and paste its lines into the dev tfvars. A plan
  that shows an image change for these three workloads means this step was missed.

### 5. Tests

`CiWorkflowTest` (comply-traceability-check) pins:

- `images` declares the three digest outputs and writes each to `$GITHUB_OUTPUT`.
- `deploy-dev`: `needs: [images, build, web, web-journey]`; the `refs/heads/platform` push condition;
  `environment: dev`; the `deploy-dev` concurrency group with `cancel-in-progress: false`; `id-token: write`.
- The deploy lines appear in the order api, worker, ingestion, each with `--image=...@$..._DIGEST`.
- The job contains no `terraform`, no `prod`, no `--async` and no `:${{ github.sha }}` tag reference.

`ops/dev/test_live_images.py` (offline `unittest`, as `ops/p5b/test_p5b.py`) feeds canned `describe` JSON for a
service and a job and checks the printed tfvars lines, and that an image without a digest is refused. It never calls
`gcloud`. Run: `python3 -I -m unittest discover -s ops/dev -p 'test_*.py'`.

### 6. Documents

- `docs/adr/ADR-015-automatic-dev-deploy.md` (Context, Options A/B/C, Decision, Consequences). Extends ADR-014.
- `docs/runbooks/operations.md`, section "Platform deploy branch": a green push to `platform` now deploys dev's three
  workloads; how to see a deploy (GitHub Environments, Cloud Run revisions); rollback with
  `gcloud run services update-traffic <service> --to-revisions=<previous>=100`; the Terraform rule from §4; prod unchanged.
- `ops/dev/README.md`: what `live_images.py` does and how to run it and its tests.

### 7. Docker Hub images through `mirror.gcr.io` (D8)

Since 2026-12-16 about 20:14 UTC, GitHub's runners get `401 incorrect username or password` from Docker Hub's token
endpoint (runs 49894389488 and 49897307075, two attempts), while Docker Hub reports no incident. Every image CI pulls
from Docker Hub was checked on `mirror.gcr.io` on 2026-12-16 and is served there, at the same digests:

| Image | Used by |
|-------|---------|
| `postgres:16-alpine`, `testcontainers/ryuk:0.12.0`, `fsouza/fake-gcs-server:1.56.1` | Testcontainers, in `platform` and `web-journey` |
| `node:26.14.0-alpine@sha256:454d0b04…`, `nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4…` | `web/Dockerfile`, in `web` and `web-journey` |
| `paketobuildpacks/builder-noble-java-tiny` (`sha256:ead07b16…`), `paketobuildpacks/ubuntu-noble-run-tiny` (`sha256:3ce6d912…`) | `spring-boot:build-image`, in `images` |

- The `platform` and `web-journey` jobs set `TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX: mirror.gcr.io/` (job-level `env`,
  not workflow-level, so `main`'s workflow stays an exact prefix for the DEC-PROTO check).
- `web/Dockerfile`'s two `FROM` lines name `mirror.gcr.io/library/node` and `mirror.gcr.io/nginxinc/nginx-unprivileged`
  with their existing digests, so the bytes are unchanged.
- The `images` job passes `spring-boot.build-image.builder` and `spring-boot.build-image.runImage` as
  `mirror.gcr.io/paketobuildpacks/...@sha256:...` (pinned: the job must never name `:latest`), plus
  `spring-boot.build-image.trustBuilder=true`, because Spring Boot treats a builder name it does not recognise as untrusted.
- The test code keeps its plain Docker Hub names; local runs are unchanged. The Render prototype's root `Dockerfile` is
  not touched.

## Consequences

- Every migration on `platform` reaches dev's database on the next green push, without a separate approval. Migrations
  already run at API start (TF-12's audited one-off commands are unchanged: publication, replay and backfill stay manual).
- Dev's Terraform tfvars fall behind the live images until the §4 step runs.
- A broken API image leaves dev on the old revision with a failed `deploy-dev` job; the worker and ingestion are not
  touched in that run.

## Rollout

Each step needs its own human approval:

1. Create the GitHub Environment `dev` and its two variables.
2. Fast-forward and push `platform`.
3. Watch the first `deploy-dev` run. It moves dev to the head of `platform`, including any pending migrations.

The first push also carries the mirror change (§7), which is what lets CI go green again.

## Out of scope

- Prod, and promotion from dev to prod.
- `comply-web` and the bootstrap image.
- Terraform changes, Terraform in CI, and Google Cloud Deploy.
- Binary Authorization and a `cosign verify` gate before deploy.
- An HTTP smoke test after deploy; Cloud Run's readiness is the gate.
- A Docker Hub login or credentials of any kind.
