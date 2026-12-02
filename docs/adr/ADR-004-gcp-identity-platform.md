# ADR-004: GCP Identity Platform for authentication

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: DEC-IDP, SEC-01, INV-07

## Context
`tenantId` must come only from the authenticated identity (SEC-01, INV-07).

## Options
1. A self-hosted OIDC provider (Keycloak). This means operating another stateful service.
2. GCP Identity Platform multi-tenancy. The tenant is read from the verified ID token: `firebase.tenant` in the decoded token (Node.js and Python Admin SDK samples), `getTenantId()` on the verified token in the Java Admin SDK.
3. Auth0 or Okta. This adds an external vendor and cost.

## Decision
Option 2. The core defines the `TenantAuthenticator` port (`comply-core`, `tenancy.application.port`). Phase 1 ships `DenyAllTenantAuthenticator` as the production adapter (comply-api main) and `TestTenantAuthenticator` under profile `test` (comply-api test sources only). `ProdSafetyConfiguration` makes the `prod` profile refuse to start if `TestTenantAuthenticator` is on the classpath.

The Identity Platform adapter arrives in Phase 4. It verifies the ID token with the Admin SDK and maps the verified tenant ID to `TenantId`. Any `tenantId` in a request body is rejected.

## Consequences
The exact token field is confirmed against a real Identity Platform tenant when the Phase 4 adapter is built. The official documentation shows the field being read from a decoded token, but it does not describe it as a "claim".

## Note (2026-12-02): how the adapter was built

The adapter arrived before the P5b deployment (spec `docs/superpowers/specs/2026-12-02-phase-5b-tenant-sign-in-design.md`). Two details differ from the Decision text above. They narrow it and do not reverse it.
- **No Admin SDK.** `IdentityPlatformVerifier` (`comply-adapters`, `adapters.identity`) uses `TokenVerifier` from `google-auth-library-oauth2-http` 1.58.0, which the module already depends on. It checks the RS256 signature against the `securetoken@system.gserviceaccount.com` X.509 certificates, the issuer `https://securetoken.google.com/<projectId>`, the audience `<projectId>`, a present unexpired `exp` with no skew, a non-blank `sub` and a non-blank `firebase.tenant`.
- **A mapping table.** Identity Platform tenant IDs are strings and `TenantId` is a UUID, so `comply.idp_tenant` maps one to the other. The tenant still comes only from the verified `firebase.tenant` field (DEC-IDP, SEC-01, INV-07).

`RuntimeConfiguration` uses `IdentityPlatformTenantAuthenticator` when `COMPLY_IDP_PROJECT_ID` is set, and `DenyAllTenantAuthenticator` otherwise. The token shape is confirmed against a real tenant on the P5b dev deployment.

## References
Google redirects `cloud.google.com/...` to `docs.cloud.google.com/...`.
- https://cloud.google.com/identity-platform/docs/multi-tenancy-managing-tenants (fetched 2026-11-21). Under "Identity verification", the Node.js sample verifies with `tenantAuth.verifyIdToken(idToken)` and reads `console.log(decodedToken.firebase.tenant);`, with the comment "This should be set to TENANT-ID. Otherwise auth/mismatching-tenant-id error thrown." The Python sample reads `decoded_token['firebase']['tenant']`. The Java sample uses `token.getTenantId()`.
- https://cloud.google.com/identity-platform/docs/multi-tenancy-authentication (fetched 2026-11-21). The plan cited this page, but it does not mention `firebase.tenant`. It states that a tenant user is returned with `user.tenantId` set.
