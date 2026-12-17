# RGW-6 — Rule Governance Workbench live-run lessons: evidence

- Spec: `docs/superpowers/specs/2026-12-14-rgw-6-live-run-lessons-design.md` (Gate A, approved 2026-12-14 on 79d7113, recorded at 01813dd)
- Plan: `docs/superpowers/plans/2026-12-14-rgw-6-live-run-lessons.md` (Gate B approved 2026-12-14, recorded at 834f19e)
- Branch: `worktree-comply-crawler-normalizer-scan`. Everything here is local. Nothing was pushed, planned, applied or deployed, and no Google Cloud call was made.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| Plan | 4cf28ee | Plan RGW-6: lessons from the first live AI run, for Gate B |
| Gate B record | 834f19e | Record Gate B approval of the RGW-6 plan |
| 1 | c695720 | Add RGW-6 to the phase order and its rows to the register |
| 2 | 1dc9ba1 | Log a failed model call's status, provider code, model and location |
| 3 | 98e2bb4 | Require the AI model, location and rates when AI is on, and give the explanation prompt its shape |
| 4 | 494314b | Report a run's outcome and impact counts, and record staged_empty |
| 5 | cf4e744 | Require a reason on every accept |
| 6 | fcf448d | Ignore the service-level scaling block and drop the AI rate defaults in Terraform |
| 7 | 9b84f5d | Hold validate until proposals are decided, name the next step and ask for an accept reason |
| 8 | 12ed4fd | Record the RGW-6 local checks and the security and accessibility passes |

Task 9's own commit, "Record the RGW-6 gate evidence", is not listed: a commit cannot name its own hash. It is the commit that adds this section; `git log` shows it.

## 2. What is now verified locally

All nine RGW-6 rows are register rows in section A.24 (status IMPLEMENTED since Task 9). Test names are exact.

| Requirement | Where | Proof |
|---|---|---|
| RGW-OPS-02 | `VertexModelGatewayTest`, `ThrottleLoggingModelGatewayTest` | `RGWOPS02_aFailedReplyCarriesItsStatusAndProviderCodeButNoReplyText`, `RGWOPS02_aFailedReplyIsLoggedWithItsStatusCodeModelAndLocationOnly`, `RGWOPS02_aProviderCodeThatIsNotAnEnumNameOrIsMissingIsUnknown`, `RGWOPS02_aSuccessOrAFailureWithoutAnHttpReplyIsNotLoggedAsAFailedCall` |
| RGW-API-09 | `StagePromptSchemaTest` | `RGWAPI09_explanationV2CarriesTheExactExplanationSchemaAndV1StillRenders` |
| RGW-API-10 | `AgentWorkflowTest`, `MicrometerAgentTelemetryTest`, `AdminAiProposalApiIT` | `RGWAPI10_aRunWithAProposalIsProposedAndAFailedRunIsFailedClosedWithZeroCounts`, `RGWAPI10_aStagedRunWithNoProposalsIsNoProposalsWithItsImpactCounts`, `RGWAPI10_aVerifierFailedRunIsStillProposedAndItsReplyMatchesTheOpenApiDocument`, `RGWAPI10_eachOutcomeHasItsOwnRunsCounterTag` |
| RGW-API-11 | `AdminAiProposalApiIT`, `AcceptReasonMigrationIT` (Testcontainers PostgreSQL) | `RGWAPI11_anAcceptNeedsAKnownReasonWhichIsStoredAndShownInHistory`, `RGWAPI11_v14TiesTheReasonToTheActionAndKeepsReasonlessAcceptsFromBefore` |
| RGW-API-12 | `AiCostConfigurationTest` | `RGWAPI12_withProposalsOrExplanationsOnEachUnsetKeyIsNamedAndStartupFails`, `RGWAPI12_withAiOffNothingIsRequiredAndAMissingRateIsZero` |
| RGW-TF-02 | `InfraPolicyTest` | `RGWTF02_bothCloudRunModulesIgnoreTheServiceLevelScalingBlockAndKeepTheTemplateOne` |
| RGW-TF-03 | `InfraPolicyTest` | `RGWTF03_theAiRatesHaveNoDefaultAndAiOnRequiresAModelALocationAndBothRates` |
| RGW-TF-02, RGW-TF-03 | Terraform, offline | `validate` of `env/dev` and `env/prod` in a scratch copy (`init -backend=false`, existing provider cache): "Success! The configuration is valid." for both; `terraform fmt -recursive -check infra/terraform` clean (exit 0) |
| RGW-UX-06 | `draft-actions.spec.ts`, `draft-page.spec.ts` | `RGWUX06 does not offer validate while proposals are undecided, and says how many`, `RGWUX06 RGWUX07 does not offer validate while a proposal is undecided and names the next step` |
| RGW-UX-07 | `draft-actions.spec.ts`, `draft-page.spec.ts`, `workbench-page.spec.ts`, `labels.spec.ts`, `comply-api.spec.ts` | `RGWUX07 names the next step for every state`, `RGWUX07 updates the next step from the draft read after each command`, `RGWUX07 offers the three accept reasons, none chosen, and sends the chosen one`, `RGWUX07 names accept and reject reasons in a history, and an accept recorded without one`, `RGWUX03 RGWUX07 accepts and rejects with only the reason code` |
| RGW-UX-06, RGW-UX-07 (`P` rows) | `web/e2e-journey/journey.spec.ts`, real API with axe | `RGWUX04 RGWUX05 RGWUX06 RGWUX07 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations` (section 7, run 1 of section 8) |
| RGW-API-10 (script) | `ops/rgw5/test_rgw5.py`, 10 tests (RGW-5: 9) | Ran 10 tests, OK (section 8, item 10); `ai_run.py` reports `outcome` and `impactCounts` and exits 0, 1 or 3 (D10) |

Unit: 103 tests in 20 files (RGW-5: 97 in 20). Playwright against the fakes: 18 (unchanged). Journey: 7. Ops: 10 in `ops/rgw5` and 9 in `ops/p5b`. Java: 889 tests (sections 8 and 9).

## 3. Findings closed

RGW-5 evidence section 15, "New findings from the dev deploy", in scope per spec decision 1:

- **Gateway status** (RGW-OPS-02): a failed model reply is now logged with status, provider code, model and location, and no reply text. Tests: the four `RGWOPS02_` tests. The log line on a real 404 is still to be seen on dev (D20, section 10).
- **Explanation prompt** (RGW-API-09): `explanation.v2` carries the exact schema, and v1 still renders. Test: `RGWAPI09_explanationV2CarriesTheExactExplanationSchemaAndV1StillRenders`.
- **Empty runs** (RGW-API-10): a `STAGED` run with no proposals reports `NO_PROPOSALS` with impact counts, and `ai_run.py` exits 3 for it. Tests: the `RGWAPI10_` tests. `NO_PROPOSALS` on a real run is still to be seen (D20).
- **Review UI, validate before a decision** (RGW-UX-06): Validate is held while a proposal is undecided. Tests: the two `RGWUX06` titles and the journey.
- **Review UI, an accept stores no reason** (RGW-API-11, RGW-UX-07): an accept needs one of three reasons, stored and shown in history. Tests: the `RGWAPI11_` tests and the `RGWUX07` titles.
- **Scaling drift** (RGW-TF-02): both Cloud Run modules ignore the service-level scaling block. Test: `RGWTF02_`. That a dev plan shows `No changes.` is still to be seen (D20).
- **Stale AI defaults** (RGW-API-12, RGW-TF-03): no default rates in the app or in Terraform; AI on needs a model, a location and both rates. Tests: `RGWAPI12_` and `RGWTF03_`. The "Model location" finding is met by the same rule.

## 4. Gate B decisions applied

Approved by the human on 2026-12-14, recorded at 834f19e, with D1–D21 as written. The human's words were exactly: "Approve gate B". Verbatim from the plan:

1. **D1: the failed-call log (RGW-OPS-02, spec §4.1).**
   - The WARN line is written by `ThrottleLoggingModelGateway`, which already wraps every model call and already knows the model, not by `VertexModelGateway`. It is a structured line, `model call failed`, with key-value fields `event=model_call_failed`, `model_kind`, `http_status`, `provider_status`, `model_id` and `location`, like the other structured logs, instead of the spec's text line `vertex call failed status=… code=…`.
   - `VertexModelGateway` puts the HTTP status and the provider's code on `ModelCallException`. `providerStatus` is `UNKNOWN` unless `error.status` matches `[A-Z][A-Z_]{0,63}` (the spec's `^[A-Z_]{1,64}$`, but it must start with a letter); with no reply at all (timeout, I/O) there is no status and nothing is logged as a failed reply.
   - **Departure:** `comply.agent.model_calls` gets **no** `http_status` tag. The meter is recorded by the agent workflow, which sees only the exception's kind; carrying the status there changes the `AgentTelemetry` port for every stage. The log line carries the status. If the human wants the tag, it is one more task.
   - Tests: a 404 is logged with `http_status=404` and `provider_status=NOT_FOUND`; a seeded secret in the reply's `message` reaches neither the log nor the exception; a success, and a failure with no reply, log nothing.
2. **D2: the run outcome (RGW-API-10, spec §4.3).**
   - `RunOutcome` is derived in the domain, `RunResult.outcome()`, not in the DTO as the spec says, so the API, the telemetry and the tests share one rule. The spec's "AgentRunResult" is the existing `RunResult`.
   - `AgentTelemetry.runEnded` takes `(RunOutcome, FailReason)`. The `comply.agent.runs` counter's `outcome` tag and the run observation both say `staged`, `staged_empty` or `failed_closed`.
   - A verifier-failed proposal still counts as a proposal: such a run is `PROPOSED`.
   - `impactCounts` is zero-filled over `NEW`, `SUBSTANTIVE`, `EDITORIAL`, `UNCHANGED`, in that order, also for a failed run.
3. **D3: one type for decision reasons.** `DecisionReason` is a sealed interface that `RejectReason` and the new `AcceptReason` implement. `ReviewDecision.reason()` returns it, and the repository stores its `name()`. No string reasons in the domain.
4. **D4: R14 restores V8.** The rollback `R14__accept_reason.sql` drops `review_decision_reason_by_action`, restores V8's `review_decision_reason_check` and `review_decision_reason_iff_reject` exactly, and deletes Flyway's version `14` row. `MigrationRollbackIT` runs it.
5. **D5: test settings for AI on.** Every Spring test that turns AI on now also sets the location and both rates, through four constants in `AiTestConfiguration`. The rates are test values (300 and 2500) and are never priced.
6. **D6: the accept body is parsed before the not-found and conflict checks**, as the reject body is today: a bad body is `400 INVALID_REQUEST` even for an unknown proposal. The feature flag is still checked first (NG-05).
7. **D7: the Vertex project stays outside the guard.** RGW-API-12 names the model ID, the location and both rates. The project is already set from Terraform and is not added.
8. **D8: one guard for both features.** A new `AiCostConfiguration` (comply-api) owns the `CostModel` bean and the RGW-API-12 check, for proposals and explanations together, instead of one check in `AiConfiguration` and another in `ExplanationConfiguration` (spec §4.7). The message is fixed: `AI is enabled, so these must be set: <keys>`, listing each unset key. With AI off a missing rate is 0. A rate that is not a whole number of at least 0 fails with `<key> must be a whole number of at least 0`.
9. **D9: where the last-used values live.** The repository has no dev tfvars example to document them in (spec §4.7). Instead the four dev variables' descriptions say `Last used: gemini-3.1-flash-lite`, `global`, `250` and `1500`, with the date and "RGW-5 evidence section 9".
10. **D10: `ai_run.py` exit codes.** 0 when the run staged at least one proposal; 3 only for `NO_PROPOSALS`; 1 for everything else, including a failed run. It prints and records `outcome` and `impactCounts`.
11. **D11: the accept reason is an inline radio group, not a dialog.** The spec asks for the reject picker's `alertdialog` pattern, but the workbench's reject reason is already an inline radio group in a fieldset. The accept reason follows that real pattern: a fieldset, legend "Reason for accepting", three radios, none chosen. So there is no Cancel and no focus return to test. "Accept proposal" stays focusable while disabled (`disabledInteractive`), with the hint "Open the source text before accepting." or "Choose a reason before accepting.".
12. **D12: `nextStep(state, undecided)`.** The spec's `nextStep(state, roles, history, undecided)` takes roles and history, but the line names who acts next ("catalog reviewer", "a different operator") rather than checking who is signed in, so they are not needed. It returns `Next: decide N proposal(s)`, `Next: validate`, `Next: approve (catalog reviewer)`, `Next: publish (a different operator)`, `Published`, or null for any other state.
13. **D13: what "undecided" means.** The undecided count is the proposals in `AI_PROPOSED` or `VERIFIER_FAILED`, from the draft's proposal list. This is what the server's `PROPOSAL_UNDECIDED` check counts.
14. **D14: where the UX proof runs.** The spec names `review.spec.ts`. The mocked `review.spec.ts` is updated for the accept body, and the full path (Validate held while a proposal is undecided, accept with a reason, "Next: validate", validate, approve, "Next: publish (a different operator)", publish, "Published") runs in the real-API `e2e-journey/journey.spec.ts` with axe, where the server enforces every step.
15. **D15: how history names an accept reason.** `decisionReasonLabel(action, reason)` returns the label for an accept or reject code, and `Not recorded` for an accept stored before V14.
16. **D16: phase order.** `RGW-6` ranks after `RGW-5` and before `P5b` in `Phase.ORDER`, under DEC-RGW-ORDER. `SpecRegister` accepts `RGW-[1-6]`.
17. **D17: where the Terraform preconditions sit.** The spec puts them on the API service. The existing model-ID precondition already sits on the Vertex AI grant, which exists only while `ai_proposals_enabled` is true. The new location and rate preconditions join it there, so they apply exactly when AI is on. With AI off, the API gets both rates as `"0"`.
18. **D18: Terraform implements markers.** RGW-TF-02 and RGW-TF-03 need a code location for the traceability check. The first-line `# implements:` comments gain them: `cloudrun-service` and `cloudrun-web` gain `RGW-TF-02`, `comply-stack` and `env/dev` gain `RGW-TF-03`.
19. **D19: commits.** One local commit per task, as listed in each task. No push.
20. **D20: deferred check.** That a dev plan shows `No changes.` for the scaling block (RGW-TF-02), the log line on a real 404 (RGW-OPS-02) and `NO_PROPOSALS` on a real run are checked at the next approved dev step, not in RGW-6 (spec §4.6, §7). The evidence lists them as still open.
21. **D21: changed assertions (PROC-04).** These existing assertions change, and only these:
    - `RegisterRulesTest`: the phase order list gains `"RGW-6"`; the "bad phase" example `"RGW-6"` becomes `"RGW-7"`.
    - `ThrottleLoggingModelGatewayTest`: the gateway's constructor gains the location (`"global"`).
    - `InfraPolicyTest`:
      - Task 3 removes the check that `application.yaml` falls back to the `300` and `2500` literals;
      - Task 6 removes the rate defaults' checks, and the model-ID precondition check now reads `contains("condition     = var.ai_model_id != \"\"")`.
    - `ReviewDecisionTest` (DATA17): an accept now needs an `AcceptReason`; new refusals are added.
    - `ProposalReviewServiceTest`: accept calls gain a reason; the recorded decision's `reason()` is now `ENTAILED_AS_CITED`.
    - `AgentEvaluationTest`, `AgentTablesIT`, `AgentSeeds`, `JdbcProposalDecisionRepositoryIT`: accept calls gain a reason.
    - `MigrationRollbackIT`: `LATEST` 13 → 14. `SchemaIT`: the applied versions gain `"14"`. `ApiInfoIT`, `ApiRuntimeIT`: `schemaVersion` `"13"` → `"14"`.
    - `AdminAiProposalApiIT`, `AgentObservabilityIT`: accept bodies `null` → `{"reason": "ENTAILED_AS_CITED"}`.
    - Web: the `comply-api.spec.ts` accept test is renamed and checks the body; `review-store.spec.ts` accept commands gain a reason; `draft-actions.spec.ts` calls gain the undecided count `0` (12 lines); `draft-page.spec.ts`'s detail helper returns the proposal counts; `e2e/fakes.ts` refuses an accept without a reason; `review.spec.ts` checks the accept body; the journey's accept commands send a reason, it waits for "Published", and its title gains `RGWUX06 RGWUX07`.

## 5. PROC-04: changed assertions

No assertion was removed or loosened beyond the D21 list. The D21 list, verbatim from the plan:

21. **D21: changed assertions (PROC-04).** These existing assertions change, and only these:
    - `RegisterRulesTest`: the phase order list gains `"RGW-6"`; the "bad phase" example `"RGW-6"` becomes `"RGW-7"`.
    - `ThrottleLoggingModelGatewayTest`: the gateway's constructor gains the location (`"global"`).
    - `InfraPolicyTest`:
      - Task 3 removes the check that `application.yaml` falls back to the `300` and `2500` literals;
      - Task 6 removes the rate defaults' checks, and the model-ID precondition check now reads `contains("condition     = var.ai_model_id != \"\"")`.
    - `ReviewDecisionTest` (DATA17): an accept now needs an `AcceptReason`; new refusals are added.
    - `ProposalReviewServiceTest`: accept calls gain a reason; the recorded decision's `reason()` is now `ENTAILED_AS_CITED`.
    - `AgentEvaluationTest`, `AgentTablesIT`, `AgentSeeds`, `JdbcProposalDecisionRepositoryIT`: accept calls gain a reason.
    - `MigrationRollbackIT`: `LATEST` 13 → 14. `SchemaIT`: the applied versions gain `"14"`. `ApiInfoIT`, `ApiRuntimeIT`: `schemaVersion` `"13"` → `"14"`.
    - `AdminAiProposalApiIT`, `AgentObservabilityIT`: accept bodies `null` → `{"reason": "ENTAILED_AS_CITED"}`.
    - Web: the `comply-api.spec.ts` accept test is renamed and checks the body; `review-store.spec.ts` accept commands gain a reason; `draft-actions.spec.ts` calls gain the undecided count `0` (12 lines); `draft-page.spec.ts`'s detail helper returns the proposal counts; `e2e/fakes.ts` refuses an accept without a reason; `review.spec.ts` checks the accept body; the journey's accept commands send a reason, it waits for "Published", and its title gains `RGWUX06 RGWUX07`.

Found in the task reports, nothing else changed:
- Task 2: `ThrottleLoggingModelGatewayTest` constructor gains `"global"` (in D21).
- Task 3: the `InfraPolicyTest` removal (in D21); other test edits only add the four AI test settings (D5).
- Tasks 4 and 5: other edits to existing tests are the brief's additions (markers, new signatures, accept reasons), all in D21.
- Task 6: `InfraPolicyTest` removals and the model-ID precondition text (in D21).
- Task 7: web tests as in D21.

## 6. Security pass

Run on 2026-12-14 against the tree at 9b84f5d.

| Check | Result | Where |
|---|---|---|
| Reply text (AGT-25, INV-20) | Pass | `RGWOPS02_aFailedReplyCarriesItsStatusAndProviderCodeButNoReplyText` and `RGWOPS02_aFailedReplyIsLoggedWithItsStatusCodeModelAndLocationOnly` ran and passed in the Java build (section 8): a seeded secret in the reply's `message` is in neither the exception nor the log. `ModelCallException` has no message |
| Provider code | Pass | Only `[A-Z][A-Z_]{0,63}` passes through; anything else is `UNKNOWN`: `RGWOPS02_aProviderCodeThatIsNotAnEnumNameOrIsMissingIsUnknown` |
| Free text (OBS-03) | Pass | `RGWAPI11_anAcceptNeedsAKnownReasonWhichIsStoredAndShownInHistory` (unknown properties, unknown reasons and a missing reason are `INVALID_REQUEST`) and `RGWAPI11_v14TiesTheReasonToTheActionAndKeepsReasonlessAcceptsFromBefore` |
| No AI defaults | Pass | `grep -rn "micros-per-1k" platform/comply-api/src/main/resources/application.yaml` prints only `input-micros-per-1k: ${COMPLY_AI_COST_INPUT_MICROS_PER_1K:}` (line 120) and `output-micros-per-1k: ${COMPLY_AI_COST_OUTPUT_MICROS_PER_1K:}` (line 121). `grep -rn "= 300\|= 2500" infra/terraform` printed one line, `infra/terraform/modules/operations-monitoring/main.tf:156:      threshold_value = 30000`: an unrelated alert threshold (added in b094a57, long before RGW-6) matched by substring, not an AI rate. The exact grep `grep -rnE "= (300\|2500)$" infra/terraform` prints nothing (exit 1). `RGWAPI12_` and `RGWTF03_` tests pass |
| Untrusted text | Pass | `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing. `lint:rules`: "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." |
| Storage | Pass, as at RGW-5 | The storage grep prints only the doc comment at `web/src/app/core/auth/firebase-identity-client.ts:9` |
| CSP | Pass | `git diff 01813dd -- web/nginx` is empty |
| Dependencies | Pass | `git diff 01813dd -- web/package.json web/package-lock.json platform/pom.xml platform/comply-core/pom.xml platform/comply-adapters/pom.xml platform/comply-api/pom.xml` is empty. `npm --prefix web audit --omit=dev`: 4 high severity vulnerabilities, all through firebase, equal to RGW-5. `npm --prefix web ci` reports 9 vulnerabilities (6 high, 3 critical), equal to RGW-5 |
| Secrets | 17 findings, all reviewed false positives (human decision 2026-12-14, "Record as false positives") | See below |

**Secrets.** The committed `web`, `infra`, `ops`, `platform`, `docs/runbooks` and `.gitleaks.toml` at 9b84f5d were exported with `git archive` and scanned with gitleaks v8.28.0 (`dir .` from `-w /repo`, `--config /repo/.gitleaks.toml --redact --exit-code 1`). Result: `scanned ~4554266 bytes (4.55 MB)`, `leaks found: 17`. The scope now includes all of `platform/`, which RGW-5 did not scan (it scanned `application.yaml` only), so 14 findings are new to the scan. None of the 17 lines was changed by RGW-6: `git blame` dates each before 01813dd (2026-11-21 to 2026-12-02). No allowlist or ignore entry was added, and the scan was not run again. A second pass over the same tree wrote a redacted JSON report to a scratch folder so the findings could be listed by path:line.

Hash method: SHA-256 prefix (12 hex) and length of the matched span (the report's start to end columns on that line), not of the secret group as RGW-5 used, because the redacted report does not hold the group. No value is shown.

| Finding | Rule | SHA-256 prefix, length | Reason it is not a credential |
|---|---|---|---|
| `infra/terraform/modules/secrets/main.tf:24` | property-password-literal | `92da01474c3f`, 16 | A Secret Manager reference. Known RGW-5 false positive (human decision 2026-11-23, again 2026-12-07) |
| `infra/terraform/modules/comply-stack/db-bootstrap.sh:45` | property-password-literal | `7a8867801d65`, 28 | Shell indirection (`PGPASSWORD="\$…`), not a literal. Known RGW-5 false positive |
| `docs/runbooks/operations.md:272` | property-password-literal | `b6ee33b0105a`, 33 | A Secret Manager secret name in a `gcloud secrets versions access --secret=…` command. Known RGW-5 false positive |
| `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/PostgresTestDatabase.java:41` | property-password-literal | `ea9ab34ca9d5`, 37 | A random UUID made at run time |
| `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/testing/PostgresTestDatabase.java:77` | property-password-literal | `ea9ab34ca9d5`, 37 | A random UUID made at run time (the same expression as line 41) |
| `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/TomcatRawInputLoggingIT.java:54` | generic-api-key | `40c7cfa33c8e`, 40 | A labelled leak-test marker string |
| `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ObservabilityIT.java:286` | generic-api-key | `4e2d92458728`, 28 | A labelled leak-test marker string |
| `platform/comply-observability/src/test/java/io/github/mjh5153/comply/observability/TenantRefHasherTest.java:51` | generic-api-key | `4dba66b48933`, 40 | A fixed hex test key for the hasher |
| `platform/comply-ingestion/src/test/java/io/github/mjh5153/comply/runtime/ingestion/IngestionJobIT.java:282` | property-password-literal | `b7f1ce398ce2`, 16 | A deliberately wrong password built from the test password |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:60` | property-password-literal | `5d149d29be5c`, 30 | A deliberate fake sample (a short literal) fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:62` | property-password-literal | `5623b01a2941`, 31 | A deliberate fake sample (a short literal) fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:73` | property-password-literal | `4efa0281f0f7`, 22 | A deliberate fake sample fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:74` | property-password-literal | `f1fad824f286`, 21 | A deliberate fake sample fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:75` | property-password-literal | `3c6d99cb986e`, 66 | A deliberate fake sample fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:77` | property-password-literal | `2d6a905f0ecc`, 27 | A deliberate fake sample fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/RepositoryHygieneTest.java:78` | property-password-literal | `86265353e608`, 22 | A deliberate fake sample fed to the repo's own SEC-18 scanner |
| `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java:213` | property-password-literal | `b9131c9a7280`, 19 | A regex pattern, not a value |

## 7. Accessibility pass

Checked by the unit tests, the mocked Playwright run and the real-API journey with axe (run 1, section 8).

| Item | Result |
|---|---|
| Validate held (RGW-UX-06) | Pass. Validate is not offered while a proposal is undecided, and the note says how many must be decided first (`RGWUX06 does not offer validate while proposals are undecided, and says how many`, `RGWUX06 RGWUX07 does not offer validate while a proposal is undecided and names the next step`) |
| Next step (RGW-UX-07) | Pass. One line in a polite live region (`<p class="next-step" aria-live="polite">`), updated from the draft read after each command (`RGWUX07 names the next step for every state`, `RGWUX07 updates the next step from the draft read after each command`) |
| Accept reason (RGW-UX-07) | Pass. A fieldset with the legend "Reason for accepting", three radios, none chosen. "Accept proposal" stays in the tab order with `aria-disabled` and points to its hint by `aria-describedby` (`RGWUX07 offers the three accept reasons, none chosen, and sends the chosen one`) |
| History (RGW-UX-07) | Pass. Accept and reject reasons are named; an accept from before V14 reads "Not recorded" (`RGWUX07 names accept and reject reasons in a history, and an accept recorded without one`) |
| Journey | Pass. Two operators take a draft from AI proposal to published by keyboard alone, with no axe violations (`RGWUX04 RGWUX05 RGWUX06 RGWUX07 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations`, 51.9s, run 1 of section 8) |
| Not covered | A screen-reader run and a contrast check by hand |

## 8. Local checks

From a clean `npm --prefix web ci`, from the worktree root, on 2026-12-14, at 9b84f5d.

| # | Command | Result |
|---|---|---|
| 1 | `npm --prefix web ci` | added 567 packages, audited 568; 9 vulnerabilities (6 high, 3 critical) |
| 2 | `npm --prefix web run api:check` | "Generated API types match admin-catalog.yaml." |
| 3 | `npm --prefix web run lint` | "All files pass linting." |
| 4 | `npm --prefix web run lint:rules` | "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." |
| 5 | `npm --prefix web test` | Test Files 20 passed (20); Tests 103 passed (103) |
| 6 | `npm --prefix web run build` | initial total 617.02 kB raw (main 608.45 kB, styles 8.58 kB), 144.45 kB transfer; no budget warning |
| 7 | `npm --prefix web run e2e:image` | image `comply-web:e2e` built |
| 8 | `npm --prefix web run e2e` | 18 passed (41.5s) |
| 9 | the real-API journey (Build commands steps 1 to 4) | see below: 7 passed (1.7m), no axe violations, on attempt 1 |
| 10 | `python3 -I -B -m unittest discover -s ops/rgw5 -p 'test_*.py'`; the same for `ops/p5b` | Ran 10 tests, OK; Ran 9 tests, OK |
| 11 | Terraform offline, scratch copy: `init -backend=false -input=false -plugin-dir=<env>/.terraform/providers`, `validate -no-color` for dev and prod; `terraform fmt -recursive -check infra/terraform` | dev "Success! The configuration is valid."; prod "Success! The configuration is valid."; fmt no output, exit 0 |
| 12 | `DOCKER_HOST=… ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-5` | BUILD SUCCESS, all 8 modules, at 9b84f5d. Total time 17:47 min, finished 2026-12-14T20:46:39-05:00. Tests: 889 run, 0 failures, 0 errors, 0 skipped (unit 556, integration 333), summed from the `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files. The RGW-6 rows belong to phase RGW-6, which is not due at `-Dcomply.phase=RGW-5`, so the traceability check classes them as "pending" |

Bundle: initial total 617.02 kB raw (main 608.45 kB, styles 8.58 kB), 144.45 kB transfer. Lazy chunks: draft-page 91.48 kB, unnamed 26.49 kB, workbench-page 19.57 kB, queue-page 6.85 kB, drafts-page 3.42 kB, and two small unnamed chunks of 2.60 kB and 717 B. RGW-5 was 617.00 kB raw and 144.68 kB transfer.

**Real-API journey.** Machine load was high all day (Task 7 saw load averages near 539 and could not get 7 of 7 in one run). Load before attempt 1 was 42.96 (1 minute). Attempt 1, run after `e2e:image`, with the journey API from the Build commands on 127.0.0.1:8093 (`/health` answered `{}`) and stopped afterwards (no `ReviewJourneyServer` left running):

| # | Test | Result |
|---|---|---|
| 1 | `RGWUX04 RGWUX05 RGWUX06 RGWUX07 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations` | passed (51.9s) |
| 2 | `RGWUX04 a proposal another reviewer decided meanwhile reloads and names its state` | passed (6.0s) |
| 3 | `RGWUX04 a draft another operator changed meanwhile reloads and names its state` | passed (3.2s) |
| 4 | `RGWUX04 the approver cannot publish: the page says why and the API refuses it` | passed (2.7s) |
| 5 | `RGWUX04 RGWUX05 a reviewer rejects a draft by keyboard after a confirmation that names the reason` | passed (7.3s) |
| 6 | `RGWUX05 the sign-in page and the drafts list have no axe violations` | passed (10.3s) |
| 7 | `RGWUX04 the API answers the browser's CORS preflight for the web origin and refuses any other` | passed (1.3s) |

`7 passed (1.7m)`. This was the only run in Task 8 and it was clean, so there is no failed run to record here. Task 7's report records its own earlier runs, which failed on timeouts under load (run 1: 5 passed, 2 failed; run 2: 6 passed, 1 failed; run 3: test 6 alone passed).

Lock files: `infra/terraform/env/dev/.terraform.lock.hcl` and `env/prod/.terraform.lock.hcl` hash `dfeee6b0c905ba9c20264db710b62cd9d957baf1878261a81819a57e64a84c94` before and after every check. Neither file was staged. No `terraform` command ran inside `infra/terraform/env/*`.

## 9. Gate build

| Item | Value |
|---|---|
| Command | `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-6 -Dcomply.gate=true` |
| Commit | 12ed4fd, with Task 9's register edits (spec section A.24 and `platform/README.md`) in the working tree, not yet committed |
| Result | BUILD SUCCESS, all 8 modules; the traceability check passed with the nine RGW-6 rows IMPLEMENTED |
| Finished | 2026-12-14T21:07:50-05:00 |
| Total time | 14:40 min |
| Tests | 889 run, 0 failures, 0 errors, 0 skipped: unit 556 (surefire), integration 333 (failsafe), summed from the `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files |

All 15 Java test names in section 2 are in those reports, none with a failure or error. The only thing the gate run did not cover is that the build ran before the commit of these edits, which change no code. No other Maven build was running when it started.

## 10. Still open

- The deferred checks of D20, at the next approved dev step: `No changes.` for the scaling block at the next approved dev plan (RGW-TF-02); the log line on a real failed reply (RGW-OPS-02); `NO_PROPOSALS` on a real run (RGW-API-10).
- The `http_status` meter tag on `comply.agent.model_calls`, if D1's departure stands: it is not built, and is one more task if the human wants it.
- Deploying the API and the web together (spec section 7: an older comply-web cannot accept), and turning AI on in dev. Each is its own approval.
- Every item RGW-5 section 15 carries that RGW-6 leaves out (spec section 6), as is.

## 11. PROC-08

Approved by the human on 2026-12-15 ("Approve proc08"), on e34837c.

The final whole-branch review (opus, 834f19e..e34837c) said "ready to merge with fixes". The human approved PROC-08 as it stands, with these left open for later:
- No test pins `explanation.v2` as the default prompt version (RGW-API-09).
- `docs/runbooks/agent-proposals.md` still describes the old contract: no accept body, no `outcome` or `impactCounts`, rate defaults, location from `region`, and no startup guard.
- The deploy and rollback coupling is not written down for operators. Accept fails while the API and web differ in either direction. Rolling back only the API image on a V14 database breaks accept. R14 refuses once reasoned accepts exist.
- The R14 comment should say to run it in one transaction, and it names the wrong failing constraint.
- With AI off, Terraform sends rates `"0"` rather than blank (a D17 wording decision).
- The RGW-OPS-02 spec row text still requires the `http_status` tag that D1 dropped.

### Addendum, 2026-12-15: fixes after PROC-08

The first four items above were fixed after approval, in one fix pass, and given a scoped re-review that found all three findings addressed:
- `f13b10a`: two `RGWAPI09_` tests in `ExplanationConfigurationTest` pin `explanation.v2` as the default, in code and in `application.yaml`. Both fail with either default reverted to v1, and pass as committed.
- `2628ab6`: `docs/runbooks/agent-proposals.md` now covers the accept body and reasons, `outcome` and `impactCounts`, no rate defaults, the startup guard, the required `ai_vertex_location`, and a "Deploy and rollback" section (deploy API and web together; an API-only rollback on V14 breaks accept; R14 refuses once reasoned accepts exist).
- `8b22560`: the R14 comment says to run it in one transaction and names `review_decision_reason_check`. No SQL changed.

Tests run: ExplanationConfigurationTest 6/6, MigrationRollbackIT and AcceptReasonMigrationIT 3/3, InfraPolicyTest, ArchitectureTest and the traceability tests 60/60. The full gate build was not re-run. Still open: the runbook paragraph on a blank project or location (lines 49-51) needs a wording fix to match the new guard; the AI-off `"0"` values (D17); the RGW-OPS-02 row text.

### Addendum, 2026-12-16: the last open items

The human asked for the remaining items to be done ("Yes do all 1 to 5").
- `docs/runbooks/agent-proposals.md`: the paragraph on a blank project or location now matches the startup guard. With
  AI on, a blank location stops startup. Only a blank project still wires the gateway that fails every call.
- RGW-OPS-02: the spec row and §4.1 now say the meter carries no `http_status` tag, as D1 (§4) decided.
- D17: the AI-off rates stay `"0"`. With both flags off nothing reads them, and `"0"` is a valid rate. Dev picks them up
  at its next approved apply.
- Billing is still open: the human reads the Vertex AI figure for 2026-12-12 and 2026-12-13 from the Cloud Console.
