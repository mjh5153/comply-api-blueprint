# Phase 3b — Agent Proposals: Design Specification

- Date: 2026-11-26
- Status: Approved at Gate A (human, 2026-11-26, "Approve Gate A"; design approved 2026-11-26, "Yes")
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec, §9.4 and §6.4). This spec narrows it for slice P3b and does not
  override it. Where the two disagree, the umbrella spec governs and this spec is corrected.
- Decision: DEC-P3-SPLIT (human, 2026-11-25). P3a (deterministic review and publication)
  was approved on 2026-11-26 (PROC-08 in `docs/superpowers/evidence/P3a-gate.md`, approved
  at a42b137, recorded at b2d300d). This is P3b.
- Branch: `worktree-comply-crawler-normalizer-scan`, on top of the approved P3a work.

## 1. Goal and scope

Add bounded AI stages that **propose** applicability rules for a `DRAFT_PARSED` catalog
draft, verify them independently, and stage them for human review. A deterministic Java
workflow (ADR-009) calls the model; the model never chooses the next step. Nothing an
agent produces is published without a recorded human decision per proposal, and the
publish itself stays the P3a transaction under the `publisher` role.

In scope:

- the agent workflow (change impact, rule proposal, verifier, one correction);
- the secretless tool gateway and the deterministic safe-output gate;
- the durable records `inference_run`, `agent_run`, `agent_tool_invocation`;
- staged `rule_proposal` rows with a per-proposal human decision;
- the `predicate/1` JSON Schema and its type-check;
- publishing accepted rules into the ruleset (rulesets stop being empty);
- the model adapters: a deterministic scripted model for tests and evaluations, and a
  Vertex AI adapter that is off by default and tested only against a local WireMock stub;
- the offline evaluation harness (EVAL-01..15);
- agent observability (OBS-14, OBS-26, OBS-27);
- the three P3a gate decisions (§2.1).

Out of scope:

- The predicate evaluator, scans and the explanation agent (P4; AGT-19, AGT-20).
- Any live model call, GCP authentication or `terraform plan`/`apply` (PRE-05). A
  real-model evaluation needs a separate human approval.
- Google ADK / Agent Platform (AGT-31, deferred), parallel fan-out (AGT-07, deferred).
- In-place human editing of a proposal. A reviewer accepts or rejects; a correction comes
  from a new run.
- Automatic triggering from ingestion. The run is started by an operator call.

## 2. Requirements in this slice

The 65 `P3b` rows:

| Area | IDs |
|---|---|
| AI boundary and human approval | DOM-04, FR-06, NG-05, AC-05, NORM-11, NORM-12, NORM-13, NORM-14 |
| Deterministic workflow | ARCH-13, ARCH-14, ARCH-15, AGT-01, AGT-06, AGT-08, AGT-09, AGT-10, AGT-11, AGT-30, GCP-07 |
| Stage contracts | AGT-04, AGT-12, AGT-13, AGT-14, AGT-15, AGT-16, AGT-17, AGT-18, AGT-23, AGT-24 |
| Secretless tools and safe output | ARCH-16, ARCH-17, ARCH-18, AGT-03, AGT-25, AGT-26, AGT-27, AGT-28, INV-17, INV-18 |
| Loop limits and fail-closed | INV-19, INV-20 |
| Records and data minimization | AGT-21, DATA-16, DATA-17, DATA-32, DATA-34 |
| Adversarial tests | AGT-32 |
| Observability | OBS-14, OBS-26, OBS-27 |
| Evaluation | EVAL-01 to EVAL-15 |

ADR-backed rows (ARCH-14, AGT-01, AGT-09, AGT-10, AGT-11, AGT-30) are verified by
ADR-009 plus the tests that enforce the fixed sequence. EVAL-15 (kind P) is verified by
the evaluation report in the gate record.

Gate: `./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P3b -Dcomply.gate=true`
passes with every row up to and including P3b `verified`.

### 2.1 P3a gate decisions (human, 2026-11-26)

1. **Parser fixes: fix.** `CatalogMembership.conflicts` treats a draft as conflicting with
   the current member only when it is the **same normalization run**. A new run of the
   same content (for example a fixed parser) may be published. New test.
2. **Stale drafts: refuse at validate.** A new finding `STALE_DRAFT` fails validation
   (and the publish-time re-check) when the draft's run is older (`processed_at`) than
   the current published member for the same source and request key. New test.
3. **Draft state machine in the database: add a trigger.** A `BEFORE UPDATE` trigger on
   `catalog_draft` allows only the transitions of `DraftState.canMoveTo`, and allows
   `-> PUBLISHED` only when a `catalog_version` row for the draft exists in the same
   transaction. New ITs: direct SQL as `api_rw` cannot move `REJECTED -> HUMAN_APPROVED`
   or any state to `PUBLISHED`.

These are P3a corrections delivered in P3b; the tests carry the P3a row IDs they protect
(FR-07, NORM-16, INV-01) plus AC-05 where they block an AI path.

## 3. Components

| Unit | Module / package | Responsibility |
|---|---|---|
| `Predicate` schema `predicate/1` | `comply-adapters` resources `comply/schemas/predicate/1/` | JSON Schema of the umbrella §6.4 AST (closed operator set; every node carries a `locator`). |
| `PredicateTypeCheck` | `comply-core` `rules.domain` | Pure check: operators are known, `fact.*` nodes name a registered `FactDefinition` with a compatible value type, every `locator` exists in the draft's run. |
| `FactDefinition` catalogue | `rules.domain` + V8 seed | Versioned reference data: fact id, value type, allowed values, description. Seeded with a small HIPAA and NIST set (§10, open item 1). |
| `AgentStage`, `StageContract` | `comply-core` `agent.domain` | The three stages and, per stage: input/output schema name and version, max input bytes, max output tokens, timeout, retry class, iteration limit, permitted next states (AGT-23). |
| `AgentRunState` | `agent.domain` | `STARTED -> IMPACT_DONE -> PROPOSED -> VERIFIED -> (CORRECTING -> VERIFIED) -> STAGED`, any state `-> FAILED_CLOSED`. Illegal transitions throw. |
| `RunBudget` | `agent.domain` | Hard caps for one run: units, model calls, tokens, wall time, estimated cost. Exceeded ⇒ `FAILED_CLOSED` (INV-19). |
| `AgentWorkflow` | `agent.application` | The fixed sequence (§4). The only caller of `ModelGateway`. |
| `ToolGateway` | `agent.application` | Typed read-only tools with source authorization; the only staging tool is `stage_rule_proposal`, which goes through `SafeOutputGate`. Logs every call as `agent_tool_invocation`. |
| `SafeOutputGate` | `agent.application` | Deterministic checks (§5) before anything is staged. |
| `PromptTemplates` | `agent.application` | Versioned templates; source text is placed in a delimited, labelled untrusted block (ARCH-17). |
| Ports | `agent.application.port` | `ModelGateway` (exists), `AgentRecordRepository`, `ProposalRepository`, `EvidenceReader`, `AgentTelemetry`. Interfaces only (ARCH-02). |
| `ScriptedModelGateway` | `comply-adapters` test fixtures + `eval` | Deterministic model: returns fixture responses keyed by stage and input hash; can emit invalid JSON, injected operations, wrong citations, timeouts. |
| `VertexModelGateway` | `comply-adapters` `vertex` | REST call to Vertex AI `generateContent` with a response schema. Bean exists only when `comply.ai.proposals.enabled=true` and `comply.ai.vertex.*` is set. Auth through the runtime's workload identity (no key, no secret in config). Tested against WireMock only. |
| JDBC adapters | `comply-adapters` `jdbc` | Agent records and proposals on the API pool; `catalog_rule` inserts on the publisher pool inside the P3a publish transaction. |
| `AdminAiProposalController` | `comply-api` `web` | `POST /v1/admin/catalog-drafts/{draftId}/ai-proposals` (start a run), `GET .../ai-proposals` (list), `POST .../ai-proposals/{proposalId}/accept|reject`. |
| V8 migration | `comply-adapters` resources | §7. |

`agent` depends on `review.domain` (draft states) and `inference`; it never depends on
`review.application` publication types, the publisher pool or JDBC. ArchUnit enforces
this (AGT-32, INV-17).

## 4. Data flow

1. **Start** (`CATALOG_REVIEWER`, operator tenant, flag on; flag off ⇒ 404
   `FEATURE_DISABLED` on every AI endpoint). The draft must be `DRAFT_PARSED`. One `agent_run` row is created
   (`scope_type = SHARED_CATALOG`). Concurrent starts for the same draft: the second gets
   409 `CONCURRENT_UPDATE`.
2. **Change impact** (only when the current published catalog has a member for the same
   source and request key). Input: the old and new units (by locator) for changed units.
   Output: per unit `EDITORIAL | SUBSTANTIVE` with locators. Only `SUBSTANTIVE` and new
   units go to step 3. The stage cannot alter, publish or rescan; its output is a record,
   not an action (AGT-12, AGT-13).
3. **Rule proposal**, one call per selected unit, capped by `RunBudget.units`. Input: the
   unit, its defined terms and nearby exception units (read through tools). Output
   (`rule-proposal/1`): a `predicate/1` AST, required fact ids, ambiguities, confidence
   per field (`LOW|MEDIUM|HIGH`, never a bare number, DATA-34), supporting locators. No
   tenant data is reachable from any tool (AGT-15).
4. **Verifier**, one call per proposal. Input: the structured proposal and the cited
   evidence excerpts, **never** the proposer's free-text (AGT-17). Output
   (`verifier-findings/1`): `PASS | FAIL` plus findings with fixed codes
   (`NOT_ENTAILED`, `MISSING_CONDITION`, `LOGIC_ERROR`, `OVERGENERALIZED`, `CONFLICT`,
   `CITATION_WRONG`, `SOURCE_STALE`). The verifier cannot return a modified proposal
   (AGT-18); a `PASS` with findings is invalid output.
5. **One correction** (AGT-06, ARCH-15): a `FAIL` proposal is sent back to the proposer
   once with the verifier's finding codes (not its prose). The revision is verified once
   more. A second `FAIL` stages the proposal as `VERIFIER_FAILED` for the human, never as
   passing.
6. **Safe-output gate** (§5) on every proposal before staging.
7. **Stage**: `rule_proposal` rows (`AI_PROPOSED`, or `VERIFIER_FAILED`, with findings);
   the draft moves `DRAFT_PARSED -> DRAFT_AI_PROPOSED` (compare-and-set). Response 200
   with the run id, run outcome and proposal ids.

**Fail closed (INV-20, AGT-24):** invalid structured output, a schema failure, a budget
hit, a model error or timeout, or an unreadable source all end the run `FAILED_CLOSED`.
Proposals that already passed the gate stay staged; nothing is repaired or retried
silently. Response 200 with the outcome `FAILED_CLOSED` and fixed reason codes, or 503
`UNAVAILABLE` if the database is down.

**Human review** (`CATALOG_REVIEWER`): accept or reject each proposal with a reason code;
each decision is a `review_decision` row with `artifact_type = RULE_PROPOSAL`.
`VERIFIER_FAILED` proposals can only be rejected.

**Validate / approve / publish** reuse P3a. For a `DRAFT_AI_PROPOSED` draft, validation
adds: `PROPOSAL_UNDECIDED` (a proposal has no decision), `PREDICATE_INVALID` (type-check
fails), `FACT_UNDEFINED`, `LOCATOR_MISSING` for rule locators. The publish transaction
inserts one `catalog_rule` per accepted proposal into the new `ruleset_version`
(`rule_count` = number of accepted proposals). Rejected proposals are never published.

## 5. Safe-output gate (AGT-28)

Deterministic, before any staging; a failure is a fixed code and the proposal is not
staged:

| Code | Check |
|---|---|
| `SCHEMA_INVALID` | Output validates against its stage schema and `predicate/1`. |
| `OPERATION_NOT_ALLOWED` | The only operation is `stage_rule_proposal`; anything naming publish, approve, pointer, SQL, URL fetch or another tool is refused. |
| `COUNT_EXCEEDED` | At most one proposal per unit, at most `RunBudget.units` per run. |
| `CITATION_UNKNOWN` | Every locator exists in the draft's normalization run. |
| `LEAK_DETECTED` | No URL outside the source's allow-listed hosts, no credential-like string (reusing the P2b secret patterns), no tenant identifiers. |
| `SIZE_EXCEEDED` | Output within the stage's byte limit. |
| `TRANSITION_NOT_ALLOWED` | The draft is still in the state the run started from. |

## 6. Admin authorization and errors

Same operator rule, roles, separation of duties and `Problems` format as P3a §6. New
codes: 404 `PROPOSAL_NOT_FOUND`; 409 `ILLEGAL_TRANSITION` (proposal already decided,
`VERIFIER_FAILED` accepted); 404 `FEATURE_DISABLED` when the flag is off. Accepting
proposals and approving the draft are both `CATALOG_REVIEWER` actions; the publisher must
still differ from the draft approver. Responses and logs carry no source text, prompt,
model output or exception message (OBS-03, DATA-32).

## 7. Data (V8)

- `comply.inference_run`: scope type, model id, prompt template version, input hashes,
  output hash, schema name and version, validation result, status, tokens, latency, cost
  estimate. Metadata only — no prompt, no response, no reasoning (DATA-16, DATA-32).
- `comply.agent_run`: draft id, agent type and version, tool policy version, status,
  iteration count, budget outcome, timestamps.
- `comply.agent_tool_invocation`: run id, tool name, policy decision, argument and result
  hashes, status, timestamps.
- `comply.rule_proposal`: draft id, run id, unit locator, status, the validated
  `predicate/1` body plus required facts, ambiguities and confidence (the staged artifact
  itself; DATA-17: no second copy anywhere), content hash, verifier findings,
  `inference_run` ids. Status changes only by insert-time state and a
  compare-and-set to `ACCEPTED | REJECTED`.
- `comply.fact_definition` (seeded reference data, versioned).
- `comply.catalog_rule` (published, append-only, triggers as P3a): ruleset version id,
  proposal id, predicate body and hash, locators. `INSERT` for `publisher` only.
- `review_decision`: new `artifact_type` (`DRAFT` for existing rows, `RULE_PROPOSAL`) and
  actions `ACCEPT_PROPOSAL`, `REJECT_PROPOSAL`.
- `ruleset_version`: the P3a `rule_count = 0` check is replaced by a check that the count
  matches its `catalog_rule` rows (deferred constraint trigger).
- The draft-state trigger (§2.1 item 3).
- Grants: `api_rw` gets `INSERT` on the three agent tables and `rule_proposal`, and
  `UPDATE (status, version)` on `rule_proposal`. No new role holds anything on published
  tables. Retention: agent records `POL-OPS-ATTEMPT`; accepted proposals and
  `catalog_rule` `POL-REG-EVIDENCE`.

## 8. Observability

- Metrics (OBS-14), through the `comply-observability` tag guard: model call count,
  latency, input and output tokens, structured-output failures, estimated cost, all
  tagged by stage and outcome; run outcomes by reason code.
- Each stage writes its `inference_run` with agent type and version and input and output
  hashes (OBS-26).
- One `agent_boundary` log event at every trust boundary: model call out and back, tool
  call, safe-output decision, staging, human decision. Fields are ids, hashes, codes and
  counts only (OBS-27).

## 9. Testing and evaluation

- Unit: stage contracts, run state machine (every legal and illegal transition), budgets,
  safe-output gate (one test per code), predicate type-check, the §2.1 validator changes.
- Integration (Testcontainers + scripted model): the full run on NIST and HIPAA fixtures;
  fail-closed on every failure kind; the correction limit; per-proposal decisions;
  publish with accepted rules; `catalog_rule` immutability; grants.
- Adversarial (AGT-32, AC-05, NORM-13, INV-17): source text with injected instructions;
  model output that names publish, approval, the pointer or SQL; invented citations;
  a verifier that tries to rewrite a proposal; direct SQL as `api_rw` against published
  tables and draft states. Every case ends with no change to any published row.
- ArchUnit: `agent` has no path to the publication use case, the publisher pool or JDBC.
- Vertex adapter: WireMock stubs for success, schema-invalid output, 429, 5xx, timeout,
  oversize; no test makes a network call outside localhost.
- Contract (TEST-17, extended): the new endpoints are added to
  `openapi/admin-catalog.yaml` and every response validates against it.
- **Evaluation harness** (EVAL-01..14): a test-scope runner over fixed fixtures with
  seeded defects (logic, citation, exception, scope) and injection cases. It computes each
  metric per stage and writes `docs/superpowers/evidence/P3b-eval.md`. Thresholds are set
  per metric in the plan; EVAL-15 is met by reporting metrics separately, never one score.
  With a scripted model these numbers measure the workflow's gates, not Vertex's quality;
  the report says so.
- Tests are named and tagged with their row IDs; no existing assertion is weakened
  (PROC-04).

## 10. Carry-overs and open items

1. **FactDefinition catalogue** (umbrella open question 3, reviewer input). P3b seeds a
   small catalogue (HIPAA covered entity / business associate, NIST control scope) marked
   `PROVISIONAL`. The human confirms or replaces it at the P3b gate; proposals naming an
   unknown fact fail validation (`FACT_UNDEFINED`).
2. Still open, human-owned: the SEC-19 secret scan, DEC-CRED rotation, the P1 deviations,
   the `source_check` disposition, the uncommitted `.terraform.lock.hcl` changes, the M-3
   assertion question.
3. P3a deferred minors stay parked in `docs/superpowers/evidence/P3a-gate.md`; a task that
   touches the same code may fix one and must say so.
4. Pre-deployment: P3b adds `comply.ai.vertex.*` settings (project, location, model id) —
   configuration, not secrets — and the runtime service account needs the Vertex AI user
   role, which is a Terraform change for the deployment phase (PRE-05).

## 11. Risks

- Synchronous runs can be slow with a real model. `RunBudget.wallTime` caps a run, and
  the response reports `FAILED_CLOSED: BUDGET_TIME` instead of hanging.
- Scripted-model evaluation can look better than reality; the report and gate record
  state that real-model quality is unmeasured.
- Seeded `FactDefinition`s are not legal advice; they stay `PROVISIONAL` until a human
  confirms them, and the runbook says so.
- Replacing the P3a `rule_count = 0` check is a schema change to a published table's
  constraint; the migration only relaxes it for counts that match real rule rows, and the
  existing empty rulesets still satisfy it. Any existing test asserting `rule_count = 0`
  as a database rule is a PROC-04 change: it is replaced by a stricter count-matches-rows
  assertion and listed in the gate record.
