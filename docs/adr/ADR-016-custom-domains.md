# ADR-016: Custom domains through Cloud Run domain mappings, with DNS at NameBright

- Status: Accepted (human, 2026-12-20, spec `docs/superpowers/specs/2026-12-20-custom-domain-design.md`)
- Requirements: RGW-TF-01, RGW-WEB-02, RGW-WEB-03
- Extends: ADR-013
- Amended: 2026-12-21, hostnames moved to `joelhess.com` (spec D9). The first candidate, `investcross.com`, was not
  the owner's: HugeDomains holds it.

## Context
The platform is about to be shown to recruiters and hiring managers. Its only URLs are Cloud Run's generated
`run.app` names, which look unfinished and change if the infrastructure changes. The owner holds `joelhess.com` at
NameBright, which also hosts its DNS. Dev scales to zero, and prod has not been created.

## Decision
- `comply.joelhess.com` serves comply-web, and `api.comply.joelhess.com` serves comply-api.
- Both are attached with Cloud Run domain mappings and Google-managed certificates, behind optional Terraform inputs
  that default to empty.
- DNS stays at NameBright, with two CNAMEs to `ghs.googlehosted.com` entered by hand.
- The API allows both the custom and the `run.app` web origins.
- comply-web switches to the custom API hostname in a separate apply, once that certificate is active.

## Alternatives
- **Global external Application Load Balancer with serverless NEGs.** Production-grade and supports Cloud Armor, but
  costs about $18 a month or more even when idle, and needs much more Terraform. It is the expected design for prod,
  and the upgrade path if domain mappings are retired.
- **Cloudflare DNS and proxy, with a Host-header origin rule.** Free, and adds a CDN, but needs a nameserver migration
  and keeps configuration outside Terraform unless a Cloudflare provider and token are added. Rewriting the Host
  header is also easy to get wrong.

## Consequences
- Domain mappings are a Preview feature, and Google does not recommend them for production. Acceptable for a dev
  showcase; revisit before prod.
- The hostnames are independent of the hosting design: moving to a load balancer or to prod changes only DNS targets.
- Domain verification and the DNS records are manual steps, recorded in the runbook ("Custom domains").
