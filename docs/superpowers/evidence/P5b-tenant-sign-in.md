# P5b — Tenant sign-in (Identity Platform): evidence

- Spec: `docs/superpowers/specs/2026-12-02-phase-5b-tenant-sign-in-design.md` (Gate A, 37565ec; approval recorded at fa5bad9)
- Plan: `docs/superpowers/plans/2026-12-02-phase-5b-tenant-sign-in.md` (Gate B, recorded at f215df3)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| 1 | e40d668 | Verify Identity Platform ID tokens for one project |
| 2 | dfe6fe8 | Map Identity Platform tenants to Comply tenants |
| 2 fix | 76a0c26 | Pin each idp_tenant constraint to its own SQL state |
| 3 | f62fe06 | Sign in tenants with Identity Platform when the project is set |
| 4 | f669e5b | Give the API its Identity Platform project and document tenant mapping |
| Final review fixes | ae665a8 | Harden the tenant sign-in runbook and correct the mapping's register note |

Review history:

- Tasks 1, 3 and 4 passed their task reviews with no fix rounds.
- Task 2 was blocked once. The plan left out a purpose-register class for `comply.idp_tenant`, which `PurposeRegisterIT`
  requires. The controller added that class with provisional values (see section 4). Task 2 then had one fix round
  (76a0c26), which tightened the constraint cases of the new IT.
- The final whole-branch review found no Critical issues. It found two Important runbook gaps (self-service sign-up was
  left on, and the multi-tenancy prerequisite was missing) and four small issues (an inaccurate register comment, a
  database outage reading as `unmapped`, a key-cache note, and the ACTIVE tenant requirement). Commit ae665a8 fixed all
  of these. The other deferred minor findings were triaged and left as they are.

## 2. What is now verified locally

| Caller | Route | Proof |
|---|---|---|
| Tenant user (Identity Platform) | a mapped tenant token sees only its own tenant | `TenantSignInIT#SEC01_INV07_DECIDP_aMappedTenantTokenSeesOnlyItsOwnTenant` |
| Tenant user | unmapped or unverifiable token → 401 | `TenantSignInIT#SEC04_DECIDP_anUnmappedOrUnverifiableTenantTokenIsUnauthorized` |
| Tenant user | a tenant ID in the request body is still rejected → 400 | `TenantSignInIT#SEC01_INV07_aBodyTenantIdIsStillRejectedWith400` |
| Verifier | a token for the project gives its tenant, subject and roles | `IdentityPlatformVerifierTest#SEC01_INV07_DECIDP_aTokenForTheProjectGivesItsTenantSubjectAndRoles` |
| Verifier | every refusal and its reason | `IdentityPlatformVerifierTest#SEC01_SEC04_everyUnverifiableTokenIsRefusedWithItsReason` |
| Verifier | roles count only as an array of strings | `IdentityPlatformVerifierTest#SEC04_DECIDP_rolesCountOnlyAsAnArrayOfStrings` |
| Verifier | no project set → refuses everything | `IdentityPlatformVerifierTest#SEC04_aVerifierWithoutAProjectRefusesEverything` |
| Verifier | expiry uses the injected clock, no skew | `IdentityPlatformVerifierTest#SEC04_expiryUsesTheInjectedClockWithNoSkew` |
| Authenticator | a mapped tenant gives exactly that principal, known roles only | `IdentityPlatformTenantAuthenticatorTest#SEC01_INV07_DECIDP_aMappedTenantGivesExactlyThatPrincipalWithKnownRolesOnly` |
| Authenticator | unmapped or unverified token gives no principal | `IdentityPlatformTenantAuthenticatorTest#SEC04_DECIDP_anUnmappedOrUnverifiedTokenGivesNoPrincipal` |
| Authenticator | a refusal is logged by reason only, never by value | `IdentityPlatformTenantAuthenticatorTest#SEC04_aRefusalIsLoggedByReasonOnlyNeverByValue` |
| Wiring | Identity Platform sign-in only when the project is set, else deny all | `TenantAuthenticatorWiringTest#SEC04_DECIDP_identityPlatformSignInOnlyWhenTheProjectIsSetElseDenyAll` |
| Mapping table | a mapped tenant gives its Comply tenant, nothing else does | `JdbcIdpTenantDirectoryIT#DECIDP_aMappedIdentityPlatformTenantGivesItsComplyTenantAndNothingElseDoes` |
| Mapping table | `api_rw` may only read; a failed lookup gives no tenant | `JdbcIdpTenantDirectoryIT#DECIDP_SEC04_theApiMayOnlyReadTheMappingAndAFailedLookupGivesNoTenant` |
| Mapping table | one IdP tenant maps to exactly one existing Comply tenant | `JdbcIdpTenantDirectoryIT#DECIDP_oneIdentityPlatformTenantMapsToExactlyOneExistingComplyTenant` |
| Terraform text | the API alone gets `COMPLY_IDP_PROJECT_ID`; the Identity Toolkit API is enabled | `InfraPolicyTest#DECIDP_SEC01_theApiVerifiesTenantTokensForItsOwnProject` |

No test uses the network. Each test signs its own tokens with a locally generated RSA key (`IdpTestTokens`).

## 3. Gaps closed

- The deployed API can now authenticate a tenant, so AC-16 and the DATA-43 replay are no longer blocked by sign-in.
  This is proven locally; the P5b deployment proves it on the deployed stack.

## 4. Gate B decisions applied

- **D1:** the mapping column is `comply_tenant_id`, and `idp_tenant` is declared a shared table in `SchemaIT`.
- **D2:** the schema version pins move from 11 to 12, and V12 gets a rollback script (`R12__idp_tenant.sql`).
- **D3:** `KNOWN_ROLES` is exactly the six role names in the plan.

The human approved all three at Gate B ("Approved", on d8ed783, recorded at f215df3).

## 5. PROC-04: changed assertions

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `SchemaIT` (`SHARED_TABLES`) | 28 (the constant; the new entry is on line 33, and the comment on line 27) | the set ended `"scan_admission", "evidence_bundle"` | the set ends `"scan_admission", "evidence_bundle", "idp_tenant"`, with a comment above explaining it | D1; adds one entry to an exemption list. No assertion is removed and every check still runs on every other table |
| `SchemaIT` (migration versions) | 83 | `containsExactly("1", ..., "11")` | `containsExactly("1", ..., "11", "12")` | D2; still an exact match |
| `MigrationRollbackIT` | 33 (and the class Javadoc, lines 26-27) | `LATEST = 11`; Javadoc "V11" | `LATEST = 12`; Javadoc "V12" | D2; the AC-17 rehearsal now also covers V12 |
| `ApiInfoIT` | 54 | `containsEntry("schemaVersion", "11")` | `containsEntry("schemaVersion", "12")` | D2; still an exact match |
| `ApiRuntimeIT` | 119 | `containsEntry("schemaVersion", "11")` | `containsEntry("schemaVersion", "12")` | D2; still an exact match |

No other existing test changed. `InfraPolicyTest` gained one new test method and nothing else. Every other test file on
this branch is new. Task 2's fix tightened a test that this branch itself added (`JdbcIdpTenantDirectoryIT`), not an
existing one.

## 6. Gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
- Commit: ae665a8
- Result: BUILD SUCCESS, finished 2026-12-02T09:50:30-05:00, total time 10:55 min.
- Tests: 816 run, 0 failures, 0 errors, 0 skipped. This counts the unit tests and the integration tests across all modules (the sum of the per-module "Results:" totals).

## 7. Gaps in the plan

1. **Purpose register class.** The plan omitted the purpose-register class for `comply.idp_tenant`. The controller added
   it with provisional values: `scope: SHARED_CATALOG` (the test demands it for a table without a `tenant_id` column)
   and `dispositionPolicyId: POL-TENANT-RESULT` (as for `tenant`). The human confirms or changes both at PROC-08.
2. **Client sign-up.** The spec and plan did not require turning off Identity Platform client sign-up. The runbook
   (`docs/runbooks/operations.md`) now does, with provisional field names. An optional code defence, refusing a token
   whose `firebase.sign_in_provider` is `anonymous`, was not built. It needs a human decision.

## 8. Still open and provisional

- **Token shape and key URL (provisional):** the ID token's claims and the X.509 key URL are confirmed on the P5b dev
  deployment.
- **Runbook REST steps (provisional):** the runbook's Identity Platform REST steps are confirmed on dev.
- **Config field names (provisional):** `multiTenant.allowTenants` and `client.permissions.disabledUserSignup` are
  confirmed on dev.
- **Key cache (provisional):** the one-hour key cache and the unknown-`kid` behaviour are watched on dev.
- **Retention policy (provisional):** the policy for `idp_tenant` is provisional (see gap 1).
- **Scheduler routes:** no IT shows a tenant token refused on the three scheduler routes. Worth adding at the P5b deploy.
- **Terraform format:** `terraform fmt -check` was judged by reading only, because Terraform was not run locally. CI runs
  it.
- **Out of scope:** creating tenants and users through the API.

## 9. PROC-08

Approved by the human on 2026-12-02 ("Approve"), on f14a4ec. The register values (§7.1) stay provisional and the anonymous sign-in guard (§7.2) stays unbuilt: neither was answered separately.
