# Phase 5b prerequisite — Tenant Sign-in (Identity Platform): Design Specification

- Date: 2026-12-02
- Status: Approved at Gate A (human, 2026-12-02, "Approve gate A", on 37565ec). The human approved the design in
  conversation on 2026-12-02 ("Yes looks right").
- Governing documents:
  - `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (the umbrella spec: §10.1, TB1 and
    DEC-IDP);
  - `docs/adr/ADR-004-gcp-identity-platform.md`.

  This spec narrows the umbrella spec and does not override it.
- Branch: `worktree-comply-crawler-normalizer-scan`.

## 1. Human decisions (2026-12-02)

1. **Tenant sign-in comes before the P5b deployment.** The deployed API has no tenant authenticator: in production the
   `TenantAuthenticator` bean is `DenyAllTenantAuthenticator`. So two P5b checks cannot run:
   - AC-16: the end-to-end test and the 25-scan load test;
   - the DLQ replay part of DATA-43.

   This slice adds tenant sign-in first. The P5b deployment has its own spec.
2. **Mapping table.** Identity Platform tenant IDs are strings, but Comply's `TenantId` is a UUID. A table maps one to
   the other. The tenant still comes only from the verified token's `firebase.tenant` field (ADR-004).
3. **Verifier library.** Use `TokenVerifier` from `google-auth-library-oauth2-http` 1.58.0, which `comply-adapters`
   already depends on. Do not add the Firebase Admin SDK. ADR-004 gets a note recording this.

## 2. Requirements

No new requirement rows. This work implements existing rows, and their tests carry the existing IDs:

| ID | What this spec adds |
|---|---|
| SEC-01 | A tenant caller is authenticated by a verified Identity Platform ID token. |
| SEC-04 | Every unset, malformed, unverifiable or unmapped input fails closed. |
| INV-07 | The tenant comes only from the verified token. |
| DEC-IDP | Production auth uses GCP Identity Platform, with the tenant claim mapped to `tenantId`. |

The register, `Phase.ORDER` and the README labels do not change.

## 3. Components

| Unit | Module | Responsibility |
|---|---|---|
| `IdentityPlatformVerifier` | `comply-adapters` | Verify a raw ID token and return the IdP tenant, subject and roles, or empty. |
| `IdpTenantDirectory` (port) and its JDBC adapter | `comply-adapters` | Map an IdP tenant ID to a `TenantId`, or empty. |
| `V12__idp_tenant.sql` | `comply-adapters` | The `comply.idp_tenant` table. |
| `IdentityPlatformTenantAuthenticator` | `comply-api` | Turn a verified token plus the mapping into an `AuthenticatedPrincipal`. |
| `RuntimeConfiguration` (changed) | `comply-api` | Make it the `TenantAuthenticator` bean when configured; otherwise keep deny-all. |
| Terraform | `comply-stack`, `project-services` | `COMPLY_IDP_PROJECT_ID` on the API, and enable `identitytoolkit.googleapis.com`. |
| Docs | `docs/adr`, `docs/runbooks` | The ADR-004 note, and a runbook section on mapping a tenant. |

## 4. Design

### 4.1 `IdentityPlatformVerifier`

- **Built from:** the GCP `projectId` and a key source.
  - Production uses Identity Platform's public keys at
    `https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com`.
  - Tests pass a local RSA public key, so no test touches the network.
- **Accepts a token only if all of these hold:**
  - the signature is a valid RS256 signature;
  - `iss` is `https://securetoken.google.com/<projectId>`;
  - `aud` equals `projectId` and is a single string;
  - `exp` is present and not past, with no clock skew (as P5a decision D2);
  - `sub` is non-blank;
  - `firebase.tenant` is a non-blank string.
- **Returns** the IdP tenant (`firebase.tenant`), the subject (`sub`) and the roles. Roles are the `roles` custom claim
  when it is an array of strings; otherwise the roles are empty.
- **Fails closed:** a null or blank token, a blank `projectId`, or any library exception gives empty.
- **Logging:** it never logs the token or claim values. A refusal logs `tenant_token_refused` with one `reason`:
  `missing`, `malformed`, `signature`, `issuer`, `audience`, `expired`, `subject`, `tenant` or `unconfigured`.
  Algorithm and key failures give `signature` (as P5a decision D3).

### 4.2 Mapping table

`V12__idp_tenant.sql`:

```sql
CREATE TABLE comply.idp_tenant (
    idp_tenant_id text PRIMARY KEY CHECK (length(idp_tenant_id) BETWEEN 1 AND 128),
    tenant_id     uuid NOT NULL UNIQUE REFERENCES comply.tenant (tenant_id)
);
GRANT SELECT ON comply.idp_tenant TO api_rw;
```

- **No row-level security.** The API must read the table before the tenant is known. The table holds no tenant data,
  only the mapping.
- **Read-only for the API.** Only `SELECT` is granted to `api_rw`. Rows are written by the migrator or operator role,
  through the runbook script.
- **The adapter:** `IdpTenantDirectory.tenantFor(String idpTenantId)` returns `Optional<TenantId>`. A missing row or a
  database error gives empty.

### 4.3 `IdentityPlatformTenantAuthenticator`

`authenticate(bearerToken)`:

1. Verify the token. If verification fails, return empty.
2. Look up `firebase.tenant` in the mapping. If there is no row, return empty and log `tenant_token_refused` with
   reason `unmapped`.
3. Build `AuthenticatedPrincipal(tenantId, sub, roles ∩ KNOWN_ROLES)`.

- `KNOWN_ROLES` is the set of role names the code already checks: `CATALOG_REVIEWER`, `CATALOG_PUBLISHER`,
  `SCAN_OPERATOR`, `OUTBOX_RELAY`, `DATA_DISPOSER` and `DERIVED_STATE_CHECK`. The plan confirms the full list from
  the code. Unknown roles are dropped.
- A tenant token cannot obtain scheduler-only behaviour: the scheduler route handling from P5a is unchanged, and the
  controllers still check the operator tenant.

### 4.4 Wiring

- **Setting:** `comply.identity.project-id` (env `COMPLY_IDP_PROJECT_ID`).
  - Set: the `TenantAuthenticator` bean (profile `!test`) is `IdentityPlatformTenantAuthenticator`.
  - Unset or blank: it stays `DenyAllTenantAuthenticator`.
- **Unchanged:**
  - there is still exactly one `TenantAuthenticator` bean;
  - the test profile and its `TestTenantAuthenticator`;
  - the prod-profile guard that refuses to start with the test authenticator on the classpath;
  - `BearerAuthenticationFilter`'s scheduler-first ordering on the three internal routes.

### 4.5 Terraform

- **API service env:** `COMPLY_IDP_PROJECT_ID = var.project_id`.
- **`project-services`:** enables `identitytoolkit.googleapis.com`.
- **Out of Terraform:** creating Identity Platform tenants and users. The runbook covers it, with `gcloud` and the REST
  API text for the operator.
- **`InfraPolicyTest`:** gains assertions for both settings. No existing assertion changes.

## 5. Errors

No change to error codes:
- a refused token gets the existing 401 `unauthenticated`;
- a missing role or the wrong tenant gets the existing 403.

## 6. Testing (no network)

Each test generates an RSA key pair and signs its own tokens.

- **`IdentityPlatformVerifierTest` (unit).**
  - It accepts a good token.
  - It refuses, each with the right `reason`:
    - a wrong issuer, audience or project;
    - an expired token, or one without `exp`;
    - an unsigned token (`alg: none`), or one signed by another key;
    - a token without `sub`, or without `firebase.tenant`;
    - a malformed or blank token, and blank configuration.
  - A `roles` claim that is not an array of strings gives no roles.
- **`IdentityPlatformTenantAuthenticatorTest` (unit, with a fake directory).**
  - A mapped tenant gives the exact principal.
  - An unmapped tenant gives empty.
  - Unknown roles are dropped.
- **`IdpTenantDirectory` adapter IT (Testcontainers Postgres).**
  - A mapped ID gives the UUID; an unknown ID gives empty.
  - `api_rw` can select but cannot insert.
- **API IT, `TenantSignInIT`, with a test verifier key.**
  - A token for mapped tenant A reads A's data and never B's.
  - An unmapped tenant gets 401.
  - A body `tenantId` still gets 400.
  - A scheduler token on `/v1/...` still gets 401.
- **Wiring test.** With `comply.identity.project-id` unset or blank, the bean is deny-all.
- **`InfraPolicyTest`:** the new env setting and the enabled API.
- **PROC-04:** no existing assertion is removed or loosened. Any change to an existing test is listed in the evidence.

## 7. Evidence

`docs/superpowers/evidence/P5b-tenant-sign-in.md` records:
- the commits;
- the tests;
- the PROC-04 list;
- the full gate build: `-Dcomply.phase=P5a -Dcomply.gate=true`, because P5b has no rows marked `IMPLEMENTED` yet.

PROC-08 approval is recorded separately.

## 8. Risks and provisional facts

- **Key format (provisional).** The keys URL serves an X.509 certificate map, not a JWKS. The plan confirms that
  `TokenVerifier` 1.58.0 reads that format; `javap` and source inspection only, with no network. If it does not, the
  plan adds a small key loader that parses the map.
- **Token shape (provisional).** Identity Platform multi-tenant ID tokens are expected to carry `firebase.tenant`, with
  `iss` and `aud` based on the project ID. ADR-004's sources support this, and the P5b deployment confirms it on dev.
- **Fail closed on key outage.** A failure to fetch the keys refuses the call with reason `signature`.
- **Out of scope:**
  - creating tenants or users through the API;
  - token refresh, sign-out and UI sign-in;
  - per-tenant identity providers;
  - caching the mapping.
