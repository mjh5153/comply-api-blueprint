<!-- implements: FR-06, NG-05, OBS-27 -->
# Agent proposals runbook

## What it does

A catalog reviewer starts one run per draft. The run reads the draft's normalized units, asks a model which
units are new or substantively changed, proposes one rule per such unit, and has a second, separate model
call verify each proposal against its source. The run stages proposals only. It moves the draft from
`DRAFT_PARSED` to `DRAFT_AI_PROPOSED` and writes `rule_proposal` rows with status `AI_PROPOSED` (verified)
or `VERIFIER_FAILED` (failed verification after one correction). It never approves, publishes or moves the
current-version pointer. A human then accepts or rejects each proposal. Publication copies the accepted
proposals into the ruleset as rules; a proposal that was not accepted by a human is never published, and the
database refuses to store an acceptance that has no matching review decision.

The model never chooses tools and never writes anything. The deterministic workflow calls the tools, and every
model output passes the safe-output gate (schema, operation, count, citations, leak patterns, size, and a type
check of each proposal's predicate against the fact catalog and the run's locators) before anything is staged.

## Turning it on

The feature is off by default. To enable it on `comply-api`, set:

| Setting | Holds |
|---|---|
| `COMPLY_AI_PROPOSALS_ENABLED=true` | The feature flag (`comply.ai.proposals.enabled`). |
| `COMPLY_AI_VERTEX_PROJECT` | The Google Cloud project that hosts the model. |
| `COMPLY_AI_VERTEX_LOCATION` | The Vertex AI location. |
| `COMPLY_AI_VERTEX_MODEL_ID` | The model id the run records on every inference. |

These are configuration, not secrets. The per-call timeout is `comply.ai.vertex.timeout` (`PT30S`).
The cost model is `comply.ai.cost.input-micros-per-1k` and `comply.ai.cost.output-micros-per-1k`, from
`COMPLY_AI_COST_INPUT_MICROS_PER_1K` and `COMPLY_AI_COST_OUTPUT_MICROS_PER_1K`. There are no default rates. Set them
to the model's list price per 1,000 tokens, in micro-dollars. A call costs
`(inputTokens x input + outputTokens x output) / 1000` micro-dollars, using integer division. This is the recorded
cost the budgets use; the bill is what Google charges.

On Cloud Run, Terraform sets all of these from `modules/comply-stack` (RGW-5): the flag from `ai_proposals_enabled`,
the project from `project_id`, the location from `ai_vertex_location`, the model from `ai_model_id` and the rates from
`ai_cost_input_micros_per_1k` and `ai_cost_output_micros_per_1k`. Prod's API gets the same settings with the flag false and no model ID; only dev's approved apply turns the flag on. While the
flag is on, and only then, the API's service account holds `roles/aiplatform.user`; Terraform refuses the flag without
a model ID, an `ai_vertex_location` (there is no fallback to `region`) and both rates. Each change to these settings is its own approved apply.

With the flag on, the API refuses to start unless the model id, the location and both rates are set. The message is
`AI is enabled, so these must be set: ` followed by each unset key (`comply.ai.vertex.model-id`,
`comply.ai.vertex.location`, `comply.ai.cost.input-micros-per-1k`, `comply.ai.cost.output-micros-per-1k`). The same
guard applies when the explanations flag is on. With both flags off, a missing rate is 0 because nothing calls a
model. A rate that is not a whole number of at least 0 also fails startup.

With the flag on, a blank location stops startup (the guard above). The guard does not cover the project: with the
flag on and the project blank, the API starts with a model gateway that fails every call, so every run ends
`FAILED_CLOSED` with reason `MODEL_ERROR`. With both flags off, the project and location may both be blank.
A project or location that is set but malformed (the location must match `[a-z0-9-]{1,64}`, the project a plain path
segment) is different: it fails application startup, even with the flag off. Leave both blank or set both correctly.

Before first enabling, confirm the model, its location and its budget. The gateway reads `promptTokenCount`,
`candidatesTokenCount` and `thoughtsTokenCount`; thinking tokens count as output against the token and cost budgets
(DEC-THINKING-TOKENS).

## Endpoints

All four need the operator tenant and the `CATALOG_REVIEWER` role. When the flag is off, each answers 404
`FEATURE_DISABLED` before the operator and role checks, whatever the body is.

| Endpoint | Body | Response |
|---|---|---|
| `POST /v1/admin/catalog-drafts/{draftId}/ai-proposals` | none | `200` `{"runId", "state": "STAGED" or "FAILED_CLOSED", "outcome": "PROPOSED", "NO_PROPOSALS" or "FAILED_CLOSED", "reason": null or a fail reason, "proposalIds": [...], "impactCounts": {"NEW", "SUBSTANTIVE", "EDITORIAL", "UNCHANGED"}}` |
| `GET /v1/admin/catalog-drafts/{draftId}/ai-proposals` | none | `200` `{"draftId", "proposals": [{"proposalId", "unitLocator", "status", "proposal": <rule-proposal/1 document>, "findings": [{"code", "locator"}]}]}` |
| `POST /v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}/accept` | `{"reason": "<AcceptReason>"}` | `200` `{"proposalId", "status": "ACCEPTED"}` |
| `POST /v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}/reject` | `{"reason": "<RejectReason>"}` | `200` `{"proposalId", "status": "REJECTED"}` |

The reject reasons are `NOT_ENTAILED`, `CITATION_WRONG`, `LOGIC_ERROR` and the five Phase 3a reasons. A
`VERIFIER_FAILED` proposal can only be rejected. A bad or missing reject body is 400 `INVALID_REQUEST`.

The accept reasons are `ENTAILED_AS_CITED`, `VERIFIED_AGAINST_SOURCE` and `MINOR_WORDING_ONLY`. The reason is
required: a missing body, a missing or unknown reason, or an extra property is 400 `INVALID_REQUEST`.

`outcome` tells a staged run from an empty one: `PROPOSED` means at least one proposal was staged (a proposal that
failed verification still counts), `NO_PROPOSALS` means the run completed and the model classified no unit as
needing a rule, and `FAILED_CLOSED` is a run that failed closed. `impactCounts` counts the run's units by impact
class, with all four classes present and zero when empty. `ops/rgw5/ai_run.py` exits 3 on `NO_PROPOSALS`.

Errors are problem documents with `type` `urn:comply:problem:` plus the lower-hyphen code:

| Code | Status | Meaning |
|---|---|---|
| `NOT_OPERATOR` | 403 | The caller is not in the operator tenant. |
| `MISSING_ROLE` | 403 | The caller lacks `CATALOG_REVIEWER`. |
| `DRAFT_NOT_FOUND` | 404 | No such draft. |
| `PROPOSAL_NOT_FOUND` | 404 | No such proposal on that draft. |
| `FEATURE_DISABLED` | 404 | The flag is off. |
| `ILLEGAL_TRANSITION` | 409 | The draft is not `DRAFT_PARSED` (start) or `DRAFT_AI_PROPOSED` (decide), or the proposal is already decided, or it is `VERIFIER_FAILED` and was accepted. |
| `CONCURRENT_UPDATE` | 409 | A second active run on the same draft, or the proposal changed under the decision. Retry only if no run on the draft is stranded active; if every start answers 409 and no run is in progress, follow "Stale active run". |
| `UNAVAILABLE` | 503 | Storage or an unexpected failure. A run that fails this way is recorded `FAILED_CLOSED`/`ABANDONED`. |

A run that fails closed is still a `200` with `state` `FAILED_CLOSED` and a `reason`. It is not an HTTP error.

### Deploy and rollback

Deploy the API and the web app together. Accept fails while they differ, in both directions: an old web app sends no
body, and the API now requires one; a new web app sends a reason body, and an old API refuses any body on accept
(`requireNoBody`). A browser that still holds the old single-page app fails on accept until it reloads.

Do not roll back the API image alone on a database that has migration V14. Flyway ignores a migration it does not
know, so the old code starts, but it writes a null reason on accept, and `review_decision_reason_by_action` refuses
that row: every accept fails. Roll the web app and the API back together, and roll the schema back with the scripts in
"Rolling back a migration" in `operations.md` only if the older schema is wanted.

`db/rollback/R14__accept_reason.sql` refuses once any accept with a reason is stored: the old
`review_decision_reason_check` does not list the accept codes, so it fails to add and the script stops. This is by
design, because decisions are append-only. It needs an operator decision before it can run. Run it in one
transaction (`psql -1` or `--single-transaction`); otherwise the first statement commits and a later failure leaves
the column with no constraint.

## Reading a failed run

A run ends `STAGED` or `FAILED_CLOSED`. On `FAILED_CLOSED`, proposals that had already passed the gate are still
staged, and the draft moves to `DRAFT_AI_PROPOSED` only if that staging succeeds. When nothing is staged, the draft
stays as it was: either no proposal had passed the gate (the draft stays `DRAFT_PARSED` and a new run may start),
or staging itself was refused with `TRANSITION_NOT_ALLOWED` because the draft had already moved. The `reason` is
one of:

| Reason | Cause | What to do |
|---|---|---|
| `SCHEMA_INVALID` | A model output did not match its schema (or the proposal's required facts differ from its predicate's facts, or the impact list repeats a unit, or the output nests deeper than 64 levels). The predicate type check also refuses here: a fact the catalog does not define, a type mismatch or disallowed value, a predicate deeper than 16 levels or larger than 200 nodes. | Start a new run. If it repeats on the same unit, reject by hand; the model is not following the schema. |
| `OPERATION_NOT_ALLOWED` | The proposal named an operation other than `stage_rule_proposal`. | Investigate the unit text for injected instructions, then start a new run. |
| `COUNT_EXCEEDED` | More proposals than the unit budget allows. | Split the draft or raise the budget through a code change. |
| `CITATION_UNKNOWN` | The output cited a locator that is not in this draft's run, or a proposal cited the wrong unit. This covers every locator in the proposal: the unit, the supporting locators, and the predicate's scope and exception locators. | Start a new run. A repeat means the model invents citations. |
| `LEAK_DETECTED` | The output matched a leak pattern (secret assignment, AWS or Google key, private key, bearer token, a URL outside the allowed hosts, a UUID or a tenant reference). Only the pattern kind is recorded. | Review the source unit for such text. Do not paste the output anywhere; it is not stored. |
| `SIZE_EXCEEDED` | The output was over 16384 bytes. | Start a new run. |
| `TRANSITION_NOT_ALLOWED` | The draft was no longer `DRAFT_PARSED` when staging was attempted, so nothing was staged. | Another run or a human moved the draft. Re-read its state before doing anything. |
| `MODEL_ERROR` | The model call failed, or Vertex is not configured. | Check the project, location, model id and the service account's access. |
| `MODEL_TIMEOUT` | A model call exceeded `comply.ai.vertex.timeout`. | Retry once; if it repeats, check Vertex status. |
| `BUDGET_UNITS`, `BUDGET_CALLS`, `BUDGET_TOKENS`, `BUDGET_TIME`, `BUDGET_COST` | The run reached that limit. | See Budgets. |
| `SOURCE_UNREADABLE` | A unit's stored body could not be read as a JSON object. | The draft's normalization output is damaged. Reject the draft and re-run normalization. |
| `VERIFIER_INVALID` | The verifier cited a locator outside the run. | Start a new run. |
| `ROUTE_UNKNOWN` | The draft's parser has no routing (only `oscal-catalog-json` and `ecfr-full-xml` do). | Not retryable; the draft needs human review without agent proposals. |
| `TOOL_DENIED` | A tool call named a locator outside the run. | A workflow bug, not a model fault. Do not retry; report it. |
| `ABANDONED` | An unexpected exception ended the run. | Check the `ai_proposal_error` log line (exception class name only) and storage health. If even the write that records `ABANDONED` failed, the run stays active and blocks the draft: see "Stale active run". |

The counter `comply.agent.runs` with tags `outcome` and `reason` shows the mix of outcomes over time. The tables
`comply.agent_run`, `comply.inference_run` and `comply.agent_tool_invocation` hold ids, hashes, counts, codes and
versions only; they never hold a prompt, a model output or reasoning. Find a run's calls with:

```sql
select stage, unit_locator, validation, status, failure, input_tokens, output_tokens, latency_ms, cost_micros
from comply.inference_run where agent_run_id = '<run id>' order by recorded_at;
```

Proposal bodies are in `comply.rule_proposal.body`. They are the only place model-written text is stored.

## Stale active run

A draft has at most one active run (the unique index `agent_run_one_active_per_draft`). If a run ends with an
error and even the write that records it `FAILED_CLOSED`/`ABANDONED` fails (the database went away mid-run, say),
the run stays active and every new start on that draft answers 409 `CONCURRENT_UPDATE`. A run stops at its
120-second time budget (each model call times out after 30 seconds), so a run still active long after that is
stranded.

1. Find the active run and its last model call:

   ```sql
   select agent_run_id, state, started_at
   from comply.agent_run
   where draft_id = '<draft id>' and state not in ('STAGED', 'FAILED_CLOSED');

   select max(recorded_at) from comply.inference_run where agent_run_id = '<run id>';
   ```

   Go on only if `started_at` and the last `recorded_at` are both more than 15 minutes old.

2. Fail it closed with this single statement, run as a member of `api_rw`. That role is the only one granted
   `UPDATE (state, iterations, reason, budget_outcome, ended_at)` on `comply.agent_run`; no other role may do this.

   ```sql
   update comply.agent_run
      set state = 'FAILED_CLOSED', reason = 'ABANDONED', budget_outcome = 'WITHIN', ended_at = now()
    where agent_run_id = '<run id>' and draft_id = '<draft id>'
      and state not in ('STAGED', 'FAILED_CLOSED')
      and started_at < now() - interval '15 minutes';
   ```

   It must report `UPDATE 1`. `UPDATE 0` means the run already finished or is younger than 15 minutes; change
   nothing else. The V8 trigger `check_agent_run_update` refuses any change to a finished run and to the run's
   identity columns and `started_at`, so running the statement again matches no row and cannot reopen or alter a
   finished run.

3. Check the draft state. Staging and the draft move are one transaction, so a draft still in `DRAFT_PARSED` has
   nothing staged from the stranded run, and a new run may start.

`JdbcAgentRepositoryIT#ARCH13_AGT21_theRunbookStaleRunUpdateFreesTheDraftAndNeverTouchesAFinishedRun` runs this
statement as `api_rw` and checks that it frees the draft and that a second run of it changes nothing.

## Budgets

`RunBudget.DEFAULT` is: at most 25 units, 80 model calls, 400000 tokens, 120 seconds of wall time and 2000000
micro-dollars (two dollars) per run. Each unit gets one proposal call and one verifier call, plus at most one
correction round. A budget stop is not an error to retry blindly: the same draft will stop at the same limit. Split
the draft, or raise the budget through a code change reviewed like any other.

## Facts

A proposal's predicate may only name facts that the fact catalog defines. Phase 3b seeds six facts, all
`PROVISIONAL`: `hipaa.covered_entity`, `hipaa.business_associate`, `hipaa.entity_type`, `hipaa.workforce_size`,
`nist.control_baseline` and `nist.system_in_scope`. The safe-output gate refuses a proposal naming any other fact
before staging (`SCHEMA_INVALID`), so no new proposal reaches a reviewer with an undefined fact. Validation still
checks stored proposals: an accepted proposal whose fact is no longer defined is flagged `FACT_UNDEFINED` and blocks
validation. The catalog is read at startup, so a new fact definition needs a restart to take effect. The human
owner confirms or replaces the provisional seed before the facts are relied on.

## Turning it off

Set `COMPLY_AI_PROPOSALS_ENABLED=false`. Every AI endpoint then answers 404 `FEATURE_DISABLED`. Staged proposals
stay in the database. A draft in `DRAFT_AI_PROPOSED` cannot validate or publish while it has undecided proposals,
and with the feature off they cannot be decided through the API. Undecided means `AI_PROPOSED` or
`VERIFIER_FAILED`; a `VERIFIER_FAILED` proposal can only be rejected. Decide or reject them first, or reject the
draft.

## Telemetry

Metrics: the span `comply.agent.run` (key `outcome`: `staged` or `failed_closed`); the counters
`comply.agent.model.calls` (tags `stage`, `outcome`), `comply.agent.model.tokens` (tags `stage`, `direction`),
`comply.agent.model.cost` (tag `stage`, micro-dollars), `comply.agent.structured_output.failures` (tag `stage`) and
`comply.agent.runs` (tags `outcome`, `reason`); and the timer `comply.agent.model.latency` (tag `stage`). The stage
tag values are `change_impact`, `rule_proposal` and `verifier`.

The log event `agent_boundary` carries the keys `boundary`, `agent_run_id`, `draft_id`, `stage`, `proposal_id`,
`input_hash`, `output_hash`, `input_tokens`, `output_tokens`, `outcome` and `reason`. The boundaries are
`MODEL_CALL_OUT`, `MODEL_CALL_BACK`, `TOOL_CALL`, `SAFE_OUTPUT`, `STAGING` and `HUMAN_DECISION`.

Nothing logged carries prompt text, model output, predicates or tokens. An unexpected failure is logged by the
exception's simple class name only.
