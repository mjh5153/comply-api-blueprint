# ADR-015: Deploy dev automatically after the images are built

- Status: Accepted (Gate A, human, 2026-12-16, "Approve")
- Requirements: GCP-09, SEC-20, SEC-21
- Extends: ADR-014

## Context
Terraform owns every Cloud Run service and job and pins each image by digest (`api_image`, `scan_worker_image`,
`ingestion_image`, `web_image`, `bootstrap_image`). ADR-014 left deploys as manual Terraform applies. CI already signs
in to GCP as `comply-deploy`, which may deploy revisions that run as the runtime accounts and nothing else. `comply-api`
runs Flyway when it starts, so a new API revision migrates the schema before it becomes ready.

Since 2026-12-16 about 20:14 UTC, GitHub's runners get `401` from Docker Hub's token endpoint while Docker Hub reports
no incident. Without a fix no CI run goes green, so nothing could deploy.

## Options
1. **A `deploy-dev` job that uses `gcloud`.** It points the three workloads at the digests the `images` job just
   pushed. No new grants, no Terraform change.
2. **Terraform in CI.** It needs the state, wide roles, the tfvars and the Firebase key as secrets, and it would apply
   dev changes that nobody approved.
3. **Google Cloud Deploy.** More machinery than a dev-only deploy needs.

## Decision
Option 1.

- D1: dev only; prod stays a manual, approved Terraform apply.
- D2: `gcloud` in a CI job, not Terraform in CI and not Cloud Deploy.
- D3: `images` publishes `api_digest`, `scan_worker_digest` and `ingestion_digest`; `deploy-dev` deploys by digest
  only, never by tag.
- D4: `deploy-dev` needs `images`, `build`, `web` and `web-journey`, so it runs only when every CI job is green.
- D5: order is `comply-api` (waits until ready, migrates the schema), then `comply-scan-worker`, then the
  `comply-ingestion` job's image; the first failure stops the job.
- D6: no new GCP grants and no Terraform change; `ops/dev/live_images.py` and a runbook rule handle the drift.
- D7: a GitHub environment `dev` holds `COMPLY_PROJECT` and `COMPLY_REGION` and records each deploy.
- D8: CI pulls every Docker Hub image through Google's mirror, `mirror.gcr.io`, with no credentials: Testcontainers
  through `TESTCONTAINERS_HUB_IMAGE_NAME_PREFIX`, `web/Dockerfile` through its `FROM` lines, and the buildpack builder
  and run image by name and digest.
- D9: only the head of `platform` deploys. `deploy-dev` first asks GitHub for the branch head and skips the deploy when
  its own commit is not it, so a slower or re-run older workflow cannot move dev back onto an older image after a newer
  push migrated the schema.

## Consequences
- Every migration on `platform` reaches dev's database on the next green push, without a separate approval. Audited
  one-off commands (publication, replay, backfill) stay manual.
- Dev's Terraform tfvars fall behind the live images until `ops/dev/live_images.py` is run and its lines are pasted in.
- A broken API image leaves dev on the old revision and fails the job; the worker and ingestion are not touched.
- CI now depends on `mirror.gcr.io` for Docker Hub images. The builder and run image are pinned by digest, so bumping
  them is a deliberate change.
- Docker 29+ (minimum API 1.40) refused spring-boot-maven-plugin 3.5.6's image builder, which spoke Docker API 1.24;
  GitHub's runners have had Docker 29 since 2026-02-09. CI first lowered the daemon's `min-api-version` to 1.24. Since
  2026-12-16 the platform is on Spring Boot 3.5.16, whose builder negotiates a supported API version, and that step is
  gone. `CiWorkflowTest` keeps Boot at 3.5.8 or later.
- Out of scope: prod, `comply-web` and the bootstrap image, Binary Authorization, a smoke test after deploy.
