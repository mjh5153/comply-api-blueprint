# Phase 5a carry-over — Service Identity for the Scheduler and Pub/Sub Push: Design Specification

- Date: 2026-12-01
- Status: Approved at Gate A (human, 2026-12-01, "Approve gate A", on 0a2dce5). The human approved the design in
  conversation on 2026-12-01 ("Yes").
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (the umbrella
  spec, trust boundaries TB5 and TB6). This spec narrows it and does not override it.
- P5a was approved by the human on 2026-11-30 (PROC-08). This is a carry-over fix inside P5a, not a new phase.
- Branch: `worktree-comply-crawler-normalizer-scan`.

## 1. Human decisions (2026-12-01)

1. **Scope: scheduler and worker push.** One shared Google OIDC verifier serves both the Cloud Scheduler calls to the
   API and the Pub/Sub push to the worker. Tenant sign-in (Identity Platform JWTs, DEC-IDP) is out of scope.
2. **Approach: the existing Google auth library.** Use `TokenVerifier` from `google-auth-library-oauth2-http`
   (already a `comply-adapters` dependency, 1.58.0). No Spring Security, no new library.

## 2. Problem

In production nothing can authenticate:

- The API's `TenantAuthenticator` is `DenyAllTenantAuthenticator` (`RuntimeConfiguration`, profile `!test`). The three
  Cloud Scheduler jobs (`comply-outbox-drain`, `comply-disposition-run`, `comply-derived-state-check`,
  `infra/terraform/modules/comply-stack/main.tf`) send a Google OIDC token of the scheduler service account and get
  401. This is P4a gap 1 (scheduler part) and P5a gate §6.1.
- The worker's `PushAuthenticator` is `DenyAllPushAuthenticator`, so every Pub/Sub push gets 403 and no scan runs.
  This is P4a gap 2.

## 3. Goal and scope

In scope:

- verify Google-signed OIDC tokens from service accounts;
- map the scheduler service account to an operator-tenant principal, on the three internal routes only;
- accept Pub/Sub pushes from the `scan` service account only;
- the Terraform settings that give each service its expected audience and allowed email;
- an addendum evidence record.

Out of scope:

- tenant sign-in (Identity Platform) and therefore operator replay `POST /v1/admin/scans/{id}/replay`, which needs a
  human operator;
- the relay and worker database logins (P4a gaps 3 and 4);
- any `terraform plan`/`apply`, `gcloud` or deployment.

## 4. Requirements

No new requirement rows. The work implements existing rows, and their tests carry the existing IDs:

| ID | What this spec adds |
|---|---|
| SEC-01 | Service callers are authenticated by a verified Google OIDC token; no unverified identity is trusted. |
| SEC-04 | Every unset, malformed or unverifiable input fails closed. |
| REL-06 | The worker accepts pushes only from the Pub/Sub push identity (TB5). |
| SCAN-23 | The outbox drain is reachable by the scheduler identity (TB6). |

The register, `Phase.ORDER` and the README labels do not change.

## 5. Components

| Unit | Module | Responsibility |
|---|---|---|
| `GoogleOidcVerifier` | `comply-adapters` | Verify a raw token: signature, issuer, audience, expiry, `email_verified`, `email` allow-list. Returns the verified email or empty. |
| `SchedulerCallerAuthenticator` | `comply-api` | On the three internal routes only, turn a verified scheduler token into the operator principal. |
| `BearerAuthenticationFilter` (changed) | `comply-api` | On an internal route, consult `SchedulerCallerAuthenticator` first, then the `TenantAuthenticator` bean. Other routes are unchanged. |
| `GoogleOidcPushAuthenticator` | `comply-scan-worker` | `PushAuthenticator` that accepts a `Bearer` token verified for the `scan` identity. |
| Terraform | `infra/terraform/modules/comply-stack`, `pubsub` | Audience and email settings for both services; an explicit push audience. |

## 6. Design

### 6.1 `GoogleOidcVerifier`

- Built from: `audience` (string), `allowedEmails` (set of strings), and a key source. Production uses
  `TokenVerifier`'s default Google certificate location. Tests pass a local RSA public key through
  `TokenVerifier.Builder.setPublicKey`, so no test touches the network.
- Accepts a token only if all hold: valid RS256 signature; `iss` is `https://accounts.google.com`; `aud` equals
  `audience`; not expired (the library's default clock skew); `email_verified` is `true`; `email` is in
  `allowedEmails`.
- Fails closed: null or blank token, blank `audience`, empty `allowedEmails`, a token with no signature, or any
  exception from the library gives empty. It never logs the token; a refusal logs `service_token_refused` with a
  `reason` (one of `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `email`, `unconfigured`)
  and no claim values.

### 6.2 API: the scheduler principal

- Settings: `comply.scheduler-auth.audience` (env `COMPLY_SCHEDULER_AUDIENCE`) and `comply.scheduler-auth.email`
  (env `COMPLY_SCHEDULER_EMAIL`). Either unset → the authenticator accepts nothing.
- Internal routes: exactly `POST /internal/outbox/drain`, `POST /internal/disposition/run` and
  `POST /internal/derived-state/check`, matched on the exact path and method.
- A verified scheduler token on an internal route yields an `AuthenticatedPrincipal` with:
  - tenant: the configured `comply.operator-tenant-id` (unset or malformed → no principal);
  - subject: `scheduler` (the audit actor reference);
  - roles: exactly `OUTBOX_RELAY`, `DATA_DISPOSER`, `DERIVED_STATE_CHECK`.
- Why the path limit: `DATA_DISPOSER` also authorizes legal holds and tenant deletion
  (`/v1/admin/tenants/{tenantId}/holds…`, `/v1/admin/tenants/{tenantId}/deletion`). Off the internal routes the
  scheduler authenticator is never consulted, so a scheduler token there gets 401.
- On an internal route, if the scheduler authenticator gives no principal, the filter falls back to the
  `TenantAuthenticator` bean, as today. The existing internal-route ITs use test tenant tokens and keep working
  unchanged; in production the bean is deny-all, so only the scheduler can reach these routes.
- Controllers and `ScanOperatorAccess`/`OperatorAccess` are unchanged: they still require the operator tenant and the
  named role.

### 6.3 Worker: the push identity

- Settings: `comply.push-auth.audience` (env `COMPLY_PUSH_AUDIENCE`) and `comply.push-auth.email`
  (env `COMPLY_PUSH_EMAIL`). Either unset → the bean stays `DenyAllPushAuthenticator`.
- `GoogleOidcPushAuthenticator.accept(header)` is true only for `Bearer <token>` where the token passes
  `GoogleOidcVerifier` for the `scan` email.
- The worker's test configuration that supplies its own `PushAuthenticator` keeps working through the existing
  `@ConditionalOnMissingBean`.

### 6.4 Terraform

- API service env: `COMPLY_SCHEDULER_AUDIENCE = module.api.uri` (the audience the three jobs already send) and
  `COMPLY_SCHEDULER_EMAIL = module.iam.emails["scheduler"]`.
- Push subscription: set `oidc_token.audience` explicitly to the worker service URL, passed into the `pubsub` module
  as a new variable `push_audience`. Today no audience is set, so Pub/Sub uses the push endpoint URL.
- Worker service env: `COMPLY_PUSH_AUDIENCE` (the same worker URL) and
  `COMPLY_PUSH_EMAIL = module.iam.emails["scan"]`.
- If referencing the worker's own URL inside its own env would create a Terraform cycle, the audience becomes a
  fixed string variable (`var.push_audience`) set to the same value in both places, and the plan records that choice.
- `InfraPolicyTest` gains assertions for these settings; no existing assertion changes.

## 7. Errors

- API: no change to codes. A refused scheduler token is the existing 401 `unauthenticated`. A verified scheduler
  principal without the right role still gets the controller's existing 403.
- Worker: a refused push is the existing 403.

## 8. Testing (no network)

Each test generates an RSA key pair and signs its own tokens.

- `GoogleOidcVerifierTest` (unit): accepts a good token; refuses wrong audience, wrong issuer, email not allowed,
  `email_verified` false, expired, unsigned (`alg: none`), signed by another key, malformed, blank, and blank
  configuration. Each refusal gives the right `reason`.
- `SchedulerCallerAuthenticatorTest` (unit): the principal on each of the three routes, with exact tenant, subject and
  roles; no principal on other paths, on the wrong method, or with the operator tenant unset.
- API IT, `SchedulerAuthIT`: with a test verifier key, a scheduler token calls `POST /internal/derived-state/check`
  and gets 200; the same token on `POST /v1/admin/tenants/{id}/deletion` gets 401; a scheduler token with the wrong
  audience on the drain gets 401.
- Worker: `GoogleOidcPushAuthenticatorTest` (unit), and an IT push with a signed `scan` token that is processed and a
  `scheduler` token that gets 403.
- `InfraPolicyTest`: the new env settings and the explicit push audience.
- PROC-04: no existing assertion is removed or loosened. Any change to an existing test is listed in the addendum.

## 9. Evidence

`docs/superpowers/evidence/P5a-service-identity.md` records the commits, the tests and the gate build, and closes P4a
gaps 1 (scheduler part) and 2 and P5a gate §6.1's scheduler line. The full gate build
(`-Dcomply.phase=P5a -Dcomply.gate=true`) must pass. PROC-08 approval is recorded separately.

## 10. Risks and provisional facts

- **Cloud Run passes the signed token through (provisional).** Cloud Run forwards the `Authorization` header to the
  container with its signature; only `X-Serverless-Authorization` has its signature removed (Cloud Run
  service-to-service auth documentation, read 2026-12-01). The scheduler and Pub/Sub use `Authorization`. P5b confirms
  this on the deployed stack.
- **Google certificate fetch.** Production verification fetches Google's public certificates over the network and
  caches them. A fetch failure refuses the call (fail closed); the scheduler retries on its next run and Pub/Sub
  redelivers.
- **Clock skew** uses the library default.
- **Still open after this work:** operator replay needs tenant sign-in; the relay and worker database logins are
  created by hand (P4a gaps 3 and 4).
