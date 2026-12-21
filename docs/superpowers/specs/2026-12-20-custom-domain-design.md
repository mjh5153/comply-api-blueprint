# Custom domain and landing page: design

Date: 2026-12-20. Branch: `custom-domain`, base `0b951b3` (= `origin/platform`).

## Goal

Give the Comply platform stable, branded URLs that can go on a resume, LinkedIn and a portfolio:

| Hostname | Serves |
|---|---|
| `comply.joelhess.com` | `comply-web`: a public landing page at `/`, the operator workbench behind sign-in |
| `api.comply.joelhess.com` | `comply-api` |

The names must survive infrastructure changes: moving from domain mappings to a load balancer, or from dev to prod,
changes DNS targets, never the public URLs. Nothing on `main` or Render changes.

## Context

- The platform runs in dev (`comply-dev-p5b`, `us-central1`) on Cloud Run. Prod has never been created.
- `comply-web` is an Angular app on nginx. It reads `COMPLY_API_ORIGIN`, `COMPLY_FIREBASE_API_KEY` and
  `COMPLY_OPERATOR_TENANT_ID` at startup (`web/nginx/05-comply-config.sh`). Its content security policy puts
  `COMPLY_API_ORIGIN` in `connect-src`, so the policy follows that variable.
- `comply-stack` sets `local.web_origin` to the deterministic URL `https://comply-web-<project number>.us-central1.run.app`.
  It feeds both `module.web`'s `origin` (checked after apply) and the API's `COMPLY_WEB_ORIGINS`.
  `InfraPolicyTest` (RGW-TF-01) pins both.
- `WebOriginsConfiguration.parse` already accepts a comma-separated list of exact https origins.
- Every `/v1` route needs an Identity Platform token. The API is described by three checked-in OpenAPI files under
  `platform/comply-api/src/main/resources/openapi/`. There is no docs endpoint.
- Every workbench route, `/` included, sits behind `signedInGuard`. Sign-out and the 401 interceptor send
  `returnUrl: '/'`.
- CI's `deploy-dev` deploys `comply-api`, `comply-scan-worker` and `comply-ingestion`. `comply-web` is built and
  deployed by hand (runbook, "RGW-5: comply-web and the dev AI run").
- The user owns `joelhess.com` at NameBright, whose nameservers also host its DNS (registered 2026-12-21; see D9). The GitHub repo
  `mjh5153/comply-api-blueprint` is public.

## Decisions

| # | Decision |
|---|----------|
| D1 | The domains front the GCP platform, not the Render API (human, 2026-12-20, "A"). |
| D2 | Recruiters get a public landing page with static evidence. The workbench stays behind sign-in and is shown live in interviews. No demo account and no public read-only mode (human, 2026-12-20, "A"). |
| D3 | Cloud Run domain mappings (`google_cloud_run_domain_mapping`), Google-managed certificates, no cost. A global external load balancer is the documented upgrade path, expected when prod is built (human, 2026-12-20). |
| D4 | DNS stays at NameBright. Records are entered by hand. No Cloudflare: the pending Cloudflare onboarding is left unfinished (human, 2026-12-20, "keep DNS on NameBright"). |
| D5 | The landing page is a public route at `/` in `comply-web`, not a separate site (human, 2026-12-20, "A"). |
| D6 | API documentation is links to the three OpenAPI files on GitHub. No change to the API (human, 2026-12-20). |
| D7 | Dev only. The new Terraform inputs default to empty, so any stack without them behaves exactly as today. |
| D8 | The `run.app` web origin stays in the CORS allow-list beside the custom origin, as a fallback while the mapping or its certificate is unavailable. |
| D9 | Amendment (2026-12-21): the hostnames are `comply.joelhess.com` and `api.comply.joelhess.com`. The first candidate, `investcross.com`, turned out to be owned by HugeDomains and for sale, so the user registered `joelhess.com` at NameBright. Ownership is now checked with `whois` before any DNS step. |

## Changes

### 1. Terraform (`infra/terraform/modules/comply-stack`)

1. New variables `web_domain` and `api_domain`, type string, default `""`. Validation: empty, or a lower-case
   hostname without a scheme, path or trailing dot.
2. When `web_domain` is set, a `google_cloud_run_domain_mapping` in `var.region` named `var.web_domain`, with
   `metadata.namespace = var.project_id` and `spec.route_name` = the `comply-web` service name. The same for
   `api_domain` → `comply-api`.
3. `locals`:
   - `web_origin` is unchanged: it stays the `run.app` origin, and `module.web`'s post-apply check keeps using it.
   - New `custom_web_origin = var.web_domain == "" ? "" : "https://${var.web_domain}"`.
   - New `api_public_origin = var.api_domain == "" ? module.api.uri : "https://${var.api_domain}"`.
4. The API's `COMPLY_WEB_ORIGINS = join(",", compact([local.custom_web_origin, local.web_origin]))`.
5. `comply-web`'s `COMPLY_API_ORIGIN` (today `module.api.uri`) comes from a new variable,
   `web_api_origin_use_custom` (bool, default `false`): `true` selects `local.api_public_origin`, `false` keeps
   `module.api.uri`. A precondition rejects `true` while `api_domain` is empty. This makes the switch its own apply
   (§3, apply B).
6. Outputs: `web_public_url` and `api_public_url`, the custom URL when its domain is set, otherwise the `run.app`
   URL. `web_uri` stays as it is.
7. Dev tfvars (outside the repo, `~/.config/comply/dev/`) set `web_domain = "comply.joelhess.com"` and
   `api_domain = "api.comply.joelhess.com"`.

`InfraPolicyTest` RGW-TF-01 changes with it: `module.web`'s `origin` stays pinned to `local.web_origin`, and
`COMPLY_WEB_ORIGINS` is pinned to the `join(",", compact([...]))` expression. New assertions: each domain mapping
exists only behind its `!= ""` condition, and each routes to the right service.

### 2. comply-web

1. **Routes** (`web/src/app/app.routes.ts`):
   - `''` (pathMatch `full`): `LandingPage`, public, title `Comply · Rule governance for compliance teams`.
   - `sign-in`: unchanged.
   - The guarded group keeps `drafts`, `drafts/:draftId`, `drafts/:draftId/proposals` and
     `drafts/:draftId/proposals/:proposalId` at the same paths. Its empty-path child that redirected to `drafts` is
     removed.
   - `**` redirects to `''`.
2. **Destination after sign-in:** sign-out, the 401 interceptor and the sign-in page use `/drafts` when no other
   destination is given. A deep link such as `/drafts/42` is still honoured.
3. **`LandingPage`:** a standalone component with no API calls, no auth calls and no third-party resources.
   - A headline and two or three sentences on what Comply does.
   - An architecture diagram, self-hosted SVG: Cloud Run services (`comply-api`, `comply-web`, `comply-scan-worker`,
     `comply-ingestion`), Cloud SQL, Pub/Sub, Identity Platform, the Vertex AI proposal path.
   - Three or four workbench screenshots from dev with seeded demo data only. The user checks each one for
     sensitive content before it is committed.
   - Links: the repo, and the three OpenAPI files on GitHub, at
     `https://github.com/mjh5153/comply-api-blueprint/blob/platform/platform/comply-api/src/main/resources/openapi/<file>.yaml`.
   - The main button: "Sign in to the workbench" (`/sign-in`), or "Open workbench" (`/drafts`) for a visitor who is
     already signed in.
   - The user reviews the copy before it is committed.
4. **Link previews:** Open Graph and Twitter card meta tags go in the static `web/src/index.html` (crawlers do not
   run Angular): `og:title`, `og:description`, `og:url = https://comply.joelhess.com/`,
   `og:image = https://comply.joelhess.com/og.png` (1200×630, in `web/public/`) and
   `twitter:card = summary_large_image`.
5. **Security headers:** no changes. Every new asset comes from the site itself, which the policy already allows.

### 3. Rollout (dev)

Each step that changes GCP needs the user's approval first, as usual.

1. **Verify the domain.** Verify `joelhess.com` in Google Search Console with a TXT record at NameBright. This
   covers both subdomains. The account that runs `terraform apply` must be a verified owner.
2. **DNS.** At NameBright, add `comply` and `api.comply` as CNAMEs to `ghs.googlehosted.com.`
3. **Identity Platform.** Add `comply.joelhess.com` to the authorized domains.
4. **Ship the landing page.** Merge the PR into `platform`; CI deploys the API, worker and ingestion images as usual.
   Build and push the `comply-web` image by hand (runbook, RGW-5), then pin its digest in dev tfvars.
5. **Apply A** (targeted to the two mappings, `module.api` and `module.web`): the domain mappings, the two-origin
   CORS list and the new web image. Refresh live images first with `ops/dev/live_images.py`.
6. **Wait for the certificates.** Both mappings report `Ready` and `CertificateProvisioned`
   (`gcloud beta run domain-mappings describe --domain <host> --region us-central1`).
7. **Apply B:** set `web_api_origin_use_custom = true`, so `comply-web` calls `https://api.comply.joelhess.com`.
8. **Verify** (§4).

### 4. Verification

1. `curl -sI https://comply.joelhess.com/` returns 200 with a valid Google-managed certificate.
   `curl -s https://api.comply.joelhess.com/livez` returns 200.
2. CORS on `https://api.comply.joelhess.com/v1/me`: `Origin: https://comply.joelhess.com` and the `run.app`
   origin get `Access-Control-Allow-Origin`, and an unknown origin is refused.
3. `ops/rgw5/web_check.py` passes against `https://comply.joelhess.com`, and both operators sign in there
   (`/v1/me` returns 200).
4. LinkedIn Post Inspector shows the Open Graph card for `https://comply.joelhess.com/`.

### 5. Tests

- **Unit:** `/` is public. Every `drafts…` route keeps `signedInGuard`. The destination after sign-in defaults to
  `/drafts` and keeps a given deep link. `LandingPage` makes no HTTP calls, and its button changes with the
  signed-in state.
- **Playwright (`web/e2e`):** `/` renders without signing in. The button leads to `/sign-in`. Every outbound link
  starts with `https://github.com/mjh5153/comply-api-blueprint/`. `headers.spec.ts` passes unchanged.
- **`index.html`:** a test reads the built file and asserts the Open Graph and Twitter tags.
- **Terraform:** the `InfraPolicyTest` changes in §1. `terraform fmt -check` and offline `terraform validate` of
  `env/dev` and `env/prod`. `validate` does not evaluate variable values, so the targeted plan for apply A is what
  shows the mappings.

### 6. Failure handling and rollback

- **Certificate stuck provisioning** (wrong CNAME, verification missing, or an old record still in place): read the
  mapping's status conditions, fix DNS, wait. The `run.app` URLs keep working throughout, and apply B waits for the
  certificates.
- **Rollback:**
  1. Set `web_api_origin_use_custom = false` and apply: `comply-web` calls the API's `run.app` URL again.
  2. Clear `web_domain` and `api_domain` and apply: this removes the mappings and the extra CORS origin.
  3. Remove the NameBright records.
- **Mapping retired or unreliable:** build the load balancer (D3) and repoint the CNAMEs. The public URLs do not
  change.

### 7. Documentation

- `docs/runbooks/operations.md`: a new section, "Custom domains", covering the manual steps, the rollout order,
  verification, the certificate checks and rollback. The RGW-5 note that operators must use `web_uri` changes to
  `web_public_url`.
- `docs/adr/ADR-016-custom-domains.md`: domain mappings versus load balancer versus Cloudflare proxy, DNS at
  NameBright, and the upgrade path.
- `platform/README.md` and `web/README.md`: the public URLs, and the landing route.

## Out of scope

- Prod domains and the load balancer.
- Cloudflare.
- Demo accounts and public read-only access.
- Rendered API docs.
- Render and `main`.
- The root `joelhess.com` and `www`.
