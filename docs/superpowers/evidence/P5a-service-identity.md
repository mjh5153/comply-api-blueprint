# P5a carry-over — Service identity: evidence

- Spec: `docs/superpowers/specs/2026-12-01-phase-5a-service-identity-design.md` (Gate A, 1f7dd58)
- Plan: `docs/superpowers/plans/2026-12-01-phase-5a-service-identity.md` (Gate B, recorded at 660f862)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| 1 | 17c1f3c | Verify Google OIDC tokens from service accounts |
| 2 | 65d49ab | Accept the scheduler's Google token on the three internal routes |
| 3 | 7a9bb5a | Accept Pub/Sub pushes signed as the scan identity |
| 4 | daeff0c | Give the API and worker fixed caller audiences and identities |
| Final review fixes | 04a491c | Restore the marker space and wrap the filter Javadoc |

Each task passed a task review with no fix rounds. The final whole-branch review found no Critical or Important
issues. Commit 04a491c fixed its two cosmetic findings. The other minor findings were triaged and left as they are.

## 2. What is now verified locally

| Caller | Route | Proof |
|---|---|---|
| Cloud Scheduler (TB6) | `POST /internal/derived-state/check` → 200 | `SchedulerAuthIT#SEC01_SCAN23_aVerifiedSchedulerTokenRunsTheDerivedStateCheck` |
| Cloud Scheduler | tenant deletion, legal hold, GET on its route → 401 | `SchedulerAuthIT#SEC01_SEC04_theSchedulerTokenIsUnauthorizedOffItsOwnRoutes` |
| Wrong audience, identity or key | drain → 401 | `SchedulerAuthIT#SEC01_SEC04_aTokenForAnotherAudienceIdentityOrKeyIsUnauthorizedOnTheDrain` |
| Pub/Sub push (TB5) | scan token → 204, scan COMPLETED; scheduler token, wrong audience → 403 | `SignedPushIT#REL06_SEC01_aPushSignedAsTheScanIdentityRunsAndOtherTokensAreRefused` |
| Verifier | every refusal and its reason | `GoogleOidcVerifierTest` (4 tests) |
| Terraform text | audiences, identities, no self-reference | `InfraPolicyTest#SEC01_REL06_SCAN23_eachServiceKnowsItsCallersFixedAudienceAndIdentity` |

No test uses the network. Each test signs its own tokens with a locally generated RSA key.

## 3. Gaps closed

- P4a gap 1, scheduler part: the three scheduler jobs authenticate. This is proven locally; P5b proves it on the
  deployed stack.
- P4a gap 2: the worker accepts pushes from the scan identity.
- P5a gate §6.1, scheduler line.

## 4. Gate B decisions applied

- **D1:** fixed custom audiences, `comply-api-scheduler` and `comply-scan-worker-push`.
- **D2:** a token must carry `exp`, with no clock skew.
- **D3:** a wrong algorithm or a key failure gives reason `signature`.

The human approved all three at Gate B ("Approved").

## 5. PROC-04: changed assertions

| Test | Line | Before | After | Why |
|---|---|---|---|---|
| `InfraPolicyTest` (disposition job) | 148 | `audience` = `module.api.uri` | `var.scheduler_audience` | D1; still an exact match |
| `InfraPolicyTest` (derived-state job) | 504 | `audience` = `module.api.uri` | `var.scheduler_audience` | D1; still an exact match |

No other existing test changed. All the other test files on this branch are new.

## 6. Gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P5a -Dcomply.gate=true`
- Commit: 04a491c
- Result: BUILD SUCCESS, finished 2026-12-01T21:58:03-05:00, total time 09:30 min.
- Tests: 800 run, 0 failures, 0 errors, 0 skipped. This counts the unit tests and the integration tests across all
  modules.

## 7. Still open and provisional

- **Header pass-through (provisional):** Cloud Run is expected to forward the signed `Authorization` header. P5b
  confirms this on the deployed stack.
- **Token claims and audience (provisional):** Cloud Scheduler and Pub/Sub tokens are expected to carry `email` and
  `email_verified: true`, and Cloud Run to accept a custom audience. P5b confirms these.
- **Operator tenant not set:** Terraform does not set `COMPLY_OPERATOR_TENANT_ID` (see
  `docs/runbooks/review-publish.md:16`). Until it is set at deployment, the scheduler gets no principal, so it fails
  closed. The code is done and verified locally, but the deployed scheduler path depends on this setting.
- **Still out of scope:**
  - Operator replay needs tenant sign-in (Identity Platform, DEC-IDP).
  - The relay and worker database logins are still created by hand (P4a gaps 3 and 4).

## 8. PROC-08

Approved by the human on 2026-12-02 ("Approve"), on 2c6a810.
