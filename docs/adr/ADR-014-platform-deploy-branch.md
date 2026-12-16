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
