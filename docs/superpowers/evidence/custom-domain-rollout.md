# Custom domains: dev rollout evidence

- Spec: `docs/superpowers/specs/2026-12-20-custom-domain-design.md` (decisions D1–D9; D9 moved the hostnames to `joelhess.com`)
- Plan: `docs/superpowers/plans/2026-12-20-custom-domain.md`
- ADR: `docs/adr/ADR-016-custom-domains.md`
- Runbook: `docs/runbooks/operations.md`, "Custom domains"; DNS steps in `docs/runbooks/custom-domain-dns-namebright.md`
- Project: `comply-dev-p5b`, region `us-central1`. Rolled out on 2026-12-21. Every GCP, DNS and Identity Platform step was approved by the human before it ran.

Result: comply-web is served at `https://comply.joelhess.com` and comply-api at `https://api.comply.joelhess.com`. The `run.app` URLs still work.

## 1. Code

| PR | Merge on `platform` | What | CI |
|---|---|---|---|
| #25 | fc16fe7 | Terraform domain mappings and inputs, public landing page, link-preview tags, runbook, ADR-016 | run 50673792335, all jobs green |
| #26 | e5ccc7d | Hostnames moved from `investcross.com` (never owned: listed for sale by a domain reseller) to `joelhess.com`; WHOIS ownership check added to the runbook | run 50914667186, all jobs green, including `deploy-dev` |

## 2. Steps, in runbook order

| Step | What was done | Proof |
|---|---|---|
| 1. Ownership and verification | `whois joelhess.com` shows NameBright's privacy service as registrant, NS `ns1`/`ns2.namebrightdns.com`. Domain property verified in Search Console by TXT record; the account that runs Terraform was added as an owner. | `gcloud domains list-user-verified` as the Terraform account lists `joelhess.com` |
| 2. DNS | CNAMEs at NameBright: `comply` and `api.comply` → `ghs.googlehosted.com.` | `dig +short CNAME` returns `ghs.googlehosted.com.` for both |
| 3. Identity Platform | `comply.joelhess.com` added to the authorized domains | Read back: `comply-dev-p5b.firebaseapp.com`, `comply-dev-p5b.web.app`, `comply-web-650691875189.us-central1.run.app`, `comply.joelhess.com` |
| 4. comply-web image | Built from e5ccc7d (`docker build --platform=linux/amd64`), pushed, pinned as `web_image` | `comply-web@sha256:4f418508081532b3762b3b78c155eb12e76b3a2bc1f5d7eb04f76531633e59f8`; the image's `index.html` carries `og:url` `https://comply.joelhess.com/` |
| 5. Apply A | Live api, scan-worker and ingestion digests refreshed after run 50914667186 deployed; `web_domain` and `api_domain` set; plan with the four runbook targets | Plan and apply: 2 added, 2 changed, 0 destroyed (below) |
| 6. Certificates | Both mappings reached `Ready` and `CertificateProvisioned` `True` | Table below |
| 7. Apply B | `web_api_origin_use_custom = true`; plan with the two runbook targets | Plan and apply: 1 added, 1 changed, 0 destroyed (below) |
| 8. Checks | See section 3 | |

### Apply A

- Created `google_cloud_run_domain_mapping.web[0]` (`comply.joelhess.com` → `comply-web`) and `.api[0]` (`api.comply.joelhess.com` → `comply-api`), certificate mode `AUTOMATIC`.
- comply-api: `COMPLY_WEB_ORIGINS` from `https://comply-web-650691875189.us-central1.run.app` to `https://comply.joelhess.com,https://comply-web-650691875189.us-central1.run.app`. Image unchanged. The plan also dropped the `client = "gcloud"` metadata the CI deploy leaves on the service.
- comply-web: image from `sha256:2f2d1976…f074` to `sha256:4f418508…e59f8`.
- Outputs: `web_public_url = "https://comply.joelhess.com"`, `api_public_url = "https://api.comply.joelhess.com"`.

### Certificates

| Host | Mapping created | `DomainRoutable` | `Ready`, `CertificateProvisioned` |
|---|---|---|---|
| `comply.joelhess.com` | 22:51:52Z | 22:51:58Z | 23:04:05Z |
| `api.comply.joelhess.com` | 22:51:41Z | 22:51:47Z | 23:03:55Z |

About 12 minutes from mapping to certificate. HTTPS on the custom hostnames failed the TLS handshake for a few more minutes while Google's edge picked up the certificates, then returned 200.

### Apply B

- comply-web: `COMPLY_API_ORIGIN` from `https://comply-api-4r7b3qyeva-uc.a.run.app` to `https://api.comply.joelhess.com`. Image and every other setting unchanged (checked in `terraform show -json`, since the env block is sensitive in the plain plan).
- Created `terraform_data.web_api_origin_check`.
- Live revisions afterwards: `comply-web-00004-4sh`, `comply-api-00019-n46`.

## 3. Checks (step 8)

| Check | Result |
|---|---|
| `curl -s -o /dev/null -w '%{http_code}' https://comply.joelhess.com/` | `200` |
| `curl -s -o /dev/null -w '%{http_code}' https://api.comply.joelhess.com/livez` | `200` |
| comply-web CSP `connect-src` | `'self' https://api.comply.joelhess.com https://identitytoolkit.googleapis.com https://securetoken.googleapis.com` |
| CORS preflight on `/v1/drafts` | `https://comply.joelhess.com` and the `run.app` web origin allowed (200, origin echoed); an unknown origin refused (403). `/livez` is outside the `/v1/**` CORS mapping and refuses preflights by design. |
| `ops/rgw5/web_check.py` with `web` = `https://comply.joelhess.com`, `api` = `https://api.comply.joelhess.com` | `checks=23 failed=- pass=True` (root and deep-link status, CSP, headers, runtime config, preflight, other origin refused) |
| Both operators sign in at `https://comply.joelhess.com/sign-in` | Done by the human, 2026-12-21 |
| `https://comply-web-650691875189.us-central1.run.app/` | `200` |
| LinkedIn Post Inspector on `https://comply.joelhess.com/` | Not yet run |

## 4. State left behind

- Dev tfvars (`~/.config/comply/dev/dev.tfvars`, outside the repo) hold the new digests, `web_domain`, `api_domain` and `web_api_origin_use_custom = true`.
- CI `deploy-dev` still deploys only the api, scan-worker and ingestion images; comply-web changes ship by hand as in step 4.
- Rollback: runbook "Custom domains" → "Rollback".
