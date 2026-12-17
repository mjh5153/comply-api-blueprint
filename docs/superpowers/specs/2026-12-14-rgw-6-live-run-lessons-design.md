# RGW-6 — Lessons from the first live AI run: Design Specification

- Date: 2026-12-14
- Status: Approved at Gate A (human, 2026-12-14, "Approve gate A", on 79d7113). The accept reasons stand as written. The human approved the design in conversation on 2026-12-14, choice by choice
  (scope "a", accept reasons "A", the review UI "A", empty runs "A", AI defaults "A") and section by section ("Yes",
  "Looks right").
- Source: `docs/superpowers/evidence/RGW-5-gate.md` §15, "New findings from the dev deploy". RGW-5 was approved at
  PROC-08 (b8c0bf6).
- Governing documents: the umbrella spec `2026-11-07-comply-crawler-normalizer-scan-design.md` and the RGW spec
  `2026-12-05-rgw-rule-governance-workbench-design.md`. This spec narrows them and does not override them.
- Workstream: **RGW**, phase `RGW-6`.
- Branch: `worktree-comply-crawler-normalizer-scan`.

## 1. Human decisions (2026-12-14)

1. **Scope: §15's dev-deploy findings only.** These are the gateway status, the explanation prompt, empty runs, the
   review UI, the scaling drift and the stale AI defaults. Out of scope, and still carried in RGW-5 §15:
   - the P5b plan drift;
   - the carried RGW-4 and RGW-2 items;
   - image signing;
   - prod.
2. **Local only.** No push, no `terraform plan` or `apply`, no `gcloud` and no deploy. Turning AI on again in dev is a
   separate, approved step later.
3. **An accept carries a fixed reason** (`AcceptReason`), required like a reject reason. Free text stays forbidden
   (OBS-03).
4. **The review UI prevents, then guides.** Validate is not offered while a proposal is undecided, and a "Next step"
   line shows what comes next. No stepper.
5. **An empty run is a derived outcome, not a new state.** A `STAGED` run with zero proposals reports
   `NO_PROPOSALS`, with per-impact unit counts. No migration of `agent_run`, and no change to the state machine.
6. **No AI defaults.** When AI is on, the model, the location and both token rates must be set explicitly, in
   Terraform and in the app. No default rates and no model lookup table.

## 2. Verified current state (b8c0bf6)

| Area | Fact | Where |
|---|---|---|
| Gateway | 429 → `RATE_LIMITED`, any other non-2xx → `UNAVAILABLE` (`FailReason.MODEL_ERROR`). Nothing is logged. Exceptions are message-free (INV-20). Bodies are never logged (AGT-25) | `VertexModelGateway:43-47` |
| Explanation prompt | `explanation.v1` names "Schema explanation/1" without giving its shape. The schema file is `comply/schemas/explanation/1/explanation.schema.json` | `PromptTemplates:97`, `application.yaml` `comply.ai.explanations.prompt-version` |
| Explanations | They run in `comply-api` behind `comply.ai.explanations.enabled`, and startup already fails if a limit or the model ID is unset | `ExplanationConfiguration:31-107` |
| Run result | `StartRunResponse(runId, state, reason, proposalIds)`. A `STAGED` run with an empty `proposalIds` reads as success. Telemetry outcome is `staged` or `failed_closed` | `StartRunResponse`, `AgentWorkflow:163`, `MicrometerAgentTelemetry:43,72` |
| Decisions | `review_decision.reason` is checked against the reject codes only, and `reason_iff_reject` forbids a reason on any other action. An accept stores no reason | V8, `ProposalReviewService:31-50`, `AdminAiProposalController:140-147` |
| Review UI | Validate is offered on `DRAFT_PARSED` and `DRAFT_AI_PROPOSED` whatever the proposals' status. A failed validation shows a result message. Notes come from `draftActions` | `draft-actions.ts:46`, `publication-store.ts:94-95` |
| RGW-5 confusion | Validate at 14:19:13Z FAILED (`PROPOSAL_UNDECIDED`), accept at 14:22:36Z with no reason, no approval until the human acted again | RGW-5 evidence, Step 8 and §10 |
| Scaling drift | The service-level `scaling` block of `google_cloud_run_v2_service` comes back empty from the API. The module does not declare it, so every plan shows an in-place change on `comply-api` | `modules/cloudrun-service/main.tf`, RGW-5 evidence §9 |
| AI defaults | Stack and dev variables default the rates to 300 / 2500, the retired `gemini-2.5-flash` list price. An empty location means the region, but Gemini 3.x in this project answers only on `global`. `application.yaml` falls back to `:300` and `:2500`, and the scan worker's `application.yaml` hard-codes 300 / 2500 | `modules/comply-stack/main.tf:83-110`, `env/dev/main.tf:77-93`, `AiConfiguration:64-67` |
| Cost model | `CostModel` accepts zero rates. The scan worker calls no model, so its token cost is always zero | `CostModel`, `comply-scan-worker` |
| Latest migration | `V13__rule_proposal_by_draft_locator.sql` | `db/migration` |

## 3. Requirements

New rows go into the umbrella register's RGW subsection, with quote `(session decision)` and spec § `RGW-6`.
`Phase.ORDER` gains `RGW-6` after `RGW-5`. UI rows use verification `P`, which is proven by evidence records of
Vitest and Playwright runs.

| ID | Phase | Requirement | Verification |
|---|---|---|---|
| RGW-OPS-02 | RGW-6 | On a non-2xx model reply the gateway logs one WARN line with the HTTP status, the model ID, the location and the Vertex error `status` code. It logs no message text, request content or response body. `comply.agent.model_calls` carries no `http_status` tag (D1, `RGW-6-gate.md` §4). The exception stays message-free. | T |
| RGW-API-09 | RGW-6 | Prompt `explanation.v2` gives the exact `explanation/1` output shape, and the default explanation prompt version is `explanation.v2`. `explanation.v1` stays registered. | T |
| RGW-API-10 | RGW-6 | The start-run response carries `outcome` (`PROPOSED` when `STAGED` with at least one proposal, `NO_PROPOSALS` when `STAGED` with none, `FAILED_CLOSED` otherwise) and `impactCounts` (units per `NEW`, `SUBSTANTIVE`, `EDITORIAL`, `UNCHANGED`). Telemetry records `staged_empty` for `NO_PROPOSALS`. | T |
| RGW-API-11 | RGW-6 | Accepting a proposal requires a reason from `AcceptReason`. A missing body, a missing reason or an unknown reason gets `INVALID_REQUEST`. The reason is stored on the decision and returned in decision history. | T |
| RGW-API-12 | RGW-6 | With AI proposals or explanations enabled, `comply-api` fails startup unless the model ID, the location and both token rates are set. With both disabled, none of them is required. | T |
| RGW-UX-06 | RGW-6 | Validate is not offered while the draft has an undecided proposal. A note says how many proposals must be decided first. | P |
| RGW-UX-07 | RGW-6 | The draft page shows a "Next step" line derived from state, roles and history. Accept asks for a reason from a fixed list. The history shows accept reasons. | P |
| RGW-TF-02 | RGW-6 | `cloudrun-service` and `cloudrun-web` ignore the service-level `scaling` block, so it causes no plan difference. | T |
| RGW-TF-03 | RGW-6 | The AI rate variables have no default. When `ai_proposals_enabled` is true, a precondition requires `ai_model_id`, `ai_vertex_location` and both rates to be set. | T |

## 4. Design

### 4.1 Gateway status (RGW-OPS-02)

- `VertexModelGateway` reads the error JSON's `error.status` field (for example `NOT_FOUND`). If it is missing or
  not `^[A-Z_]{1,64}$`, the code is `UNKNOWN`. Nothing else from the body is read.
- On a non-2xx it logs one WARN line: `vertex call failed status=<http> code=<status> model=<id> location=<loc>`.
- Superseded by D1 (`RGW-6-gate.md` §4): no `http_status` tag is added. As first designed, the gateway would also pass the status to the existing telemetry port as an `http_status` tag on
  `comply.agent.model_calls`. The tag uses the numeric status, so it cannot carry content.
- `ModelCallException` keeps its kinds and stays message-free.
- Tests:
  - a 404 logs `status=404 code=NOT_FOUND`;
  - a body whose `message` holds a seeded secret string leaves that string out of the log, the exception and the
    meter tags;
  - a 2xx logs nothing.

### 4.2 Explanation prompt v2 (RGW-API-09)

- `PromptTemplates` gains `explanation.v2`. It keeps v1's instructions and adds the exact output shape: every
  property and required field of `explanation/1`, written the way `rule-proposal.v2` gives its shape.
- `application.yaml` sets `comply.ai.explanations.prompt-version: explanation.v2`. Stored rows keep their
  `prompt_version`.
- Tests:
  - a prompt test asserts v2 names every required field in `explanation.schema.json`, read from the schema file, so
    the two cannot drift;
  - v1 still renders.

### 4.3 Empty runs (RGW-API-10)

- `AgentWorkflow` already classifies every unit. `AgentRunResult` gains `impactCounts`, an `EnumMap` over the four
  impacts that is zero-filled and ordered.
- `StartRunResponse` adds `outcome` and `impactCounts`. `outcome` is derived in the DTO, not stored. The OpenAPI
  contract and the generated TS types are updated.
- `MicrometerAgentTelemetry` records the outcome `staged_empty` for `NO_PROPOSALS`, on both the counter and the run
  log line.
- `ops/rgw5/ai_run.py` prints `outcome=NO_PROPOSALS` and exits 3, which is distinct from pass (0) and fail (1). Its
  tests cover the new exit code.
- A run that fails closed is unchanged.

### 4.4 Accept reasons (RGW-API-11)

- A new enum, `AcceptReason`:
  - `ENTAILED_AS_CITED`: the cited text supports the rule as written;
  - `VERIFIED_AGAINST_SOURCE`: the reviewer checked the rule against the source beyond the cited units;
  - `MINOR_WORDING_ONLY`: the rule is right, and any wording issue does not change applicability.

  The human may rename or replace these at Gate A, before the plan.
- `POST …/ai-proposals/{proposalId}/accept` takes `{"reason": "<AcceptReason>"}`. It is parsed like `RejectRequest`:
  strict, no unknown properties, and every failure is the fixed `INVALID_REQUEST`. This is a breaking contract
  change. comply-web is the only client, and it changes in the same phase.
- `ProposalReviewService.accept` takes the reason. The decision records it.
- Migration `V14__accept_reason.sql`:
  - It drops `review_decision_reason_check` and `review_decision_reason_iff_reject`.
  - It adds `review_decision_reason_by_action`:
    - `REJECT` and `REJECT_PROPOSAL` need a reject code;
    - `ACCEPT_PROPOSAL` needs an accept code;
    - every other action has a NULL reason.
  - Existing accepts have no reason, so the constraint is added `NOT VALID`. PostgreSQL enforces it on every new
    or updated row and skips the existing rows, and `pg_dump` keeps it `NOT VALID`. The rows are append-only and are
    not backfilled. Nothing calls `VALIDATE CONSTRAINT`.
- The decision-history read returns the reason for accepts as well as rejects. A NULL accept reason reads as
  "not recorded".
- Tests:
  - controller tests for each `INVALID_REQUEST` case;
  - a service test that the reason is recorded;
  - `V14` integration tests:
    - an accept without a reason is refused;
    - a reject code on an accept is refused;
    - an accept code on a reject is refused;
    - an accept row inserted with no reason before V14 still loads after it.

### 4.5 Prevent, then guide (RGW-UX-06, RGW-UX-07)

- `draftActions` takes the draft's undecided proposal count from the existing proposal summary read. `validate` is
  false while the count is above zero. The note is: "Decide the N undecided proposals before validating" ("the 1
  undecided proposal" when N is 1).
- A pure function, `nextStep(state, roles, history, undecided)`, returns one of these:
  - "Next: decide N proposals";
  - "Next: validate";
  - "Next: approve (catalog reviewer)";
  - "Next: publish (a different operator)";
  - "Published";
  - nothing, for a terminal state other than `PUBLISHED`.

  The draft page shows it in a polite live region. It updates after every confirmed command and every reload.
- Accept opens a reason picker. It is the same `alertdialog` pattern and label table (`shared/ui/labels`) as the
  reject reason picker. The accept command sends the chosen reason. Cancel sends nothing.
- The history list shows accept reasons through the labels table.
- The server keeps enforcing `PROPOSAL_UNDECIDED`. The UI only mirrors it.
- Tests:
  - Vitest for `draftActions` (undecided counts 0, 1 and 2), for every `nextStep` branch, and for the reason picker
    (send, cancel, focus return);
  - the e2e `review.spec.ts` journey. Validate is unavailable with an undecided proposal. The reviewer accepts with
    a reason, sees "Next: validate", validates, approves and sees "Next: publish (a different operator)". The
    publisher then publishes and sees "Published".
  - axe stays clean.

### 4.6 Scaling drift (RGW-TF-02)

- `google_cloud_run_v2_service` in `cloudrun-service` and `cloudrun-web` gets
  `lifecycle { ignore_changes = [scaling] }`. This is the service-level block only. The template's `scaling`
  (min and max instances) stays managed.
- Proof here is `terraform validate` on both environments, plus an `InfraPolicyTest` assertion that each module
  ignores the service-level block and still sets the template block.
- That the dev plan shows `No changes.` for this is a **deferred check**. It is run and recorded at the next approved
  dev plan, and is not claimed in RGW-6.

### 4.7 No AI defaults (RGW-TF-03, RGW-API-12)

- Terraform:
  - `ai_cost_input_micros_per_1k` and `ai_cost_output_micros_per_1k` lose their defaults in the stack and in dev, and
    become `number` with `default = null`. Their validation accepts null or a non-negative integer.
  - A `precondition` on the API service, when `ai_proposals_enabled` is true, requires:
    - a non-empty `ai_model_id`;
    - a non-empty `ai_vertex_location`;
    - non-null rates.
  - When AI is off, the API's environment gets the rates as `0`.
  - Dev's tfvars example documents the last-used values, with the date and their source (RGW-5 evidence §9). These
    are `gemini-3.1-flash-lite`, `global`, 250 and 1500.
- App:
  - `application.yaml` drops the `:300` and `:2500` fallbacks.
  - `AiConfiguration` reads the rates as optional. If AI proposals or explanations are enabled, startup fails with a
    fixed message naming each unset key: the model ID, the location and either rate. Otherwise a missing rate is
    zero.
  - `ExplanationConfiguration`'s existing guard is extended the same way.
- Scan worker: its hard-coded 300 / 2500 become 0 / 0. A comment says the worker calls no model.
- Tests:
  - configuration tests for each missing key with proposals on, with explanations on, and with both off;
  - `InfraPolicyTest` for the precondition and the null defaults;
  - `terraform validate` on dev and prod.

## 5. Testing and the phase gate

- TDD for every requirement: the test is written and seen failing before the code.
- The full `./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-6` must pass. `TraceabilityIT`
  must find every `T` row of §3 covered.
- `web`: lint, the Vitest unit tests, the build, and the Playwright review journey with axe.
- `ops/rgw5`: `python3 -I -m unittest` for the test suite.
- Gate A on this spec, Gate B on the plan, subagent-driven execution with task reviews, then a final review and the
  PROC-08 phase gate with `docs/superpowers/evidence/RGW-6-gate.md`.

## 6. Out of scope

- The P5b plan drift: the scheduler `retry_config`, the dashboard JSON, the scan worker's `scaling` (which RGW-TF-02
  may incidentally fix), the two Pub/Sub service-agent members and the outbox age alert.
- The carried RGW-4 and RGW-2 items and the older items in RGW-5 §15.
- Turning AI on in dev, and any `terraform plan`, `apply`, push or deploy.
- Image signing and prod.

## 7. Risks and open items

- **Breaking accept contract.** An older comply-web build would get `INVALID_REQUEST` on accept. Mitigation: the
  API and web change in the same phase, and both are deployed together at the next approved deploy.
- **`NOT VALID` on V14.** The constraint does not cover the old accept rows, which have no reason. Accepted: they
  read as "not recorded", and a later `VALIDATE CONSTRAINT` would fail by design, so nothing calls it.
- **The `ignore_changes` scope.** If the provider later manages something useful in the service-level `scaling`
  block, it is hidden. Accepted: the stack sets scaling only on the template.
- **Unproven in dev.** `No changes.` (RGW-TF-02), the gateway log on a real 404 and `NO_PROPOSALS` on a real run are
  proven only by local tests until the next approved dev step.
