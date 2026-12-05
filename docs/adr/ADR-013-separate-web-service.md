# ADR-013: Serve the frontend from a separate Cloud Run service

- Status: Proposed (RGW, 2026-12-05; human chose a separate service in conversation, pending Gate A)
- Requirements: RGW-API-08, RGW-WEB-03, RGW-TF-01

## Context
The Angular build (ADR-012) is static files. It must be served over HTTPS and call `comply-api`.

## Options
1. **From `comply-api`, same origin.** No CORS and no new service, but a UI change ships as an API release and the
   Node build joins the Maven image build.
2. **A separate Cloud Run service `comply-web`** (unprivileged nginx). UI and API release independently; adds one
   service, its Terraform, and a cross-origin call to the API.
3. **Cloud Storage behind an HTTPS load balancer** with path routing. Cheapest per request at scale, but the most new
   infrastructure and a fixed monthly load-balancer cost.

## Decision
Option 2. Independent releases matter more than avoiding one small service. `comply-web` scales to zero, uses 128 MiB,
has its own service account and no secrets or database access. The API allows its origin through an exact-origin
CORS allowlist from `COMPLY_WEB_ORIGINS` (default empty), with no credentials; authentication stays bearer tokens, so
there is no CSRF surface.

## Consequences
nginx sets the CSP, security headers and cache rules (immutable hashed files, `no-cache` `index.html`). The UI must
tolerate an API one release behind. The operator tenant must list the `comply-web` domain as an authorized domain.
The ADR-011 connection budget is unchanged.
