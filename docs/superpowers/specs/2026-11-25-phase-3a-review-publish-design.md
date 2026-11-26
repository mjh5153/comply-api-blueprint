# Phase 3a — Review and Publish: Design Specification

- Date: 2026-11-25
- Status: Draft for Gate A (design approved in conversation, human, 2026-11-25, "Approve")
- Governing document: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`
  (the umbrella spec). This spec narrows it for slice P3a and does not override it. Where
  the two disagree, the umbrella spec governs and this spec is corrected.
- Decision: DEC-P3-SPLIT (human, 2026-11-25). Phase 3 is delivered as two gated slices: P3a
  (deterministic review and publication) then P3b (agent stages behind
  `comply.ai.proposals.enabled=false`). P2b was approved on 2026-11-25 (PROC-08 in
  `docs/superpowers/evidence/P2b-gate.md`, commit 4c63fa1). This is P3a.
- Branch: `worktree-comply-crawler-normalizer-scan`, on top of the approved P2b work.

## 1. Goal and scope

Turn a `DRAFT_PARSED` catalog draft from P2b into an immutable, published catalog version
through a deterministic, human-only workflow: validate, approve, publish (or reject). The
approving and publishing principals are different people. Publication is one atomic
transaction that creates the versions, writes an audit event and advances the single
current-version pointer.

In scope: the draft state machine from `DRAFT_PARSED` onward, deterministic validation of
catalog drafts, the general review record, immutable catalog and ruleset versions, the
`current_published` pointer, the admin API with separation of duties, the `publisher`
database role, an OpenAPI document with contract tests, and draft-age and publication-lag
metrics.

Out of scope:

- Applicability rules. P3a publishes each catalog version with an **empty** bound ruleset
  (human decision 2026-11-25). Rule drafts, the `predicate/1` schema, predicate type-checks
  and `FactDefinition` checks arrive with P3b (AI proposals) or P4 (engine).
- Everything AI: `DRAFT_AI_PROPOSED`, agent stages, safe-output, evaluations (P3b).
- `SUPERSEDED` and `WITHDRAWN` transitions other than the supersession a publish causes
  (§4). A withdraw API is not requested by any P3a row.
- Production identity (Identity Platform wiring). Production stays deny-all
  (`DenyAllTenantAuthenticator`); tests use the existing test authenticator.
- Any `terraform plan`/`apply` (PRE-05), new alert policies.

## 2. Requirements in this slice

DEC-P3-SPLIT relabels the 86 `P3` register rows as `P3a` or `P3b`. The 21 `P3a` rows:

| Area | IDs |
|---|---|
| Workflow and human approval | FR-07, AGT-05, SCAN-23, DATA-18 |
| Admin API | FR-13 (admin publication part, see below), SCAN-07, TEST-17 |
| Immutability | DATA-11, INV-01, AGT-22 |
| Atomic publication | ING-19, NORM-15, NORM-16, NORM-17, NORM-18, NORM-19, AC-06, INV-03, TF-12 |
| Credentials | AGT-29 |
| Observability | OBS-08 |

FR-13 ("status, result, cancellation, and administrative publication APIs"): P3a
implements and verifies the administrative publication part. The scan status, result and
cancellation APIs arrive with P4, and the P4 spec must name FR-13 again for them. The
register row gets a note saying so (human decision 2026-11-25, design approval).

TF-12 ("publication ... as audited one-off commands"): each publish is one audited,
idempotent-on-conflict API action under its own database role, not a background process
(human decision 2026-11-25: synchronous API transaction).

The other 65 `P3` rows become `P3b`: DOM-04, FR-06, NG-05, DATA-16, DATA-17, DATA-32,
DATA-34, ARCH-13 to ARCH-18, GCP-07, NORM-11 to NORM-14, AGT-01, AGT-03, AGT-04, AGT-06,
AGT-08 to AGT-18, AGT-21, AGT-23 to AGT-28, AGT-30, AGT-32, OBS-14, OBS-26, OBS-27,
EVAL-01 to EVAL-15, AC-05, INV-17 to INV-20.

The traceability checker's phase order becomes `P0 < P1 (P1+) < P2a < P2b < P3a < P3b < P4 < P5`.

Gate: `./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=P3a -Dcomply.gate=true`
passes with every P0, P1, P1+, P2a, P2b and P3a row `verified`.

## 3. Components

| Unit | Module / package | Responsibility |
|---|---|---|
| `DraftState`, `DraftTransition` | `comply-core` `review.domain` | The state machine: `DRAFT_PARSED -> VALIDATED -> HUMAN_APPROVED -> PUBLISHED -> SUPERSEDED`, any pre-publish state `-> REJECTED`. Illegal transitions throw. |
| `ReviewDecision` | `review.domain` | The one general review record (DATA-18): draft, action (`VALIDATE`, `APPROVE`, `REJECT`, `PUBLISH`), outcome, principal subject reference, role, decided-at, reason code, findings. Insert-only. |
| `CatalogVersion`, `CatalogVersionId`, `RulesetVersion` | `review.domain` | Immutable records. `CatalogVersionId` is `catalog_<yyyy_mm_dd>_<n>`. `RulesetVersion` binds exactly one catalog version and holds zero rules in P3a. Scope is explicit: `SharedCatalog` (AGT-22, INV-06). |
| `DraftValidator` | `review.domain` | §5 checks; returns findings with fixed codes, never document text. |
| `ReviewService` | `review.application` | validate, approve, reject: load draft, check role and state, decide, record, compare-and-set the draft. |
| `PublicationService` | `review.application` | The publish transaction (§4) through the `PublicationRepository` port. |
| Ports | `review.application.port` | `DraftRepository`, `ReviewDecisionRepository`, `PublicationRepository`, `ReviewTelemetry`. |
| JDBC adapters | `comply-adapters` `jdbc` | Reviewer adapters on the existing API pool; the publication adapter on a **separate** `publisher` pool. |
| `AdminCatalogDraftController` | `comply-api` `web` | `POST /v1/admin/catalog-drafts/{draftId}/validate|approve|reject|publish`. |
| `OperatorAccess` | `comply-api` `security` | Admin authorization (§6). |
| OpenAPI document | `comply-api` resources | `openapi/admin-catalog.yaml`, the contract the TEST-17 tests check responses against. |
| V7 migration | `comply-adapters` resources | Tables, triggers, role and grants (§7). |

## 4. Data flow

1. **Validate** (`CATALOG_REVIEWER`): `DRAFT_PARSED -> VALIDATED` when every §5 check
   passes; otherwise the draft stays `DRAFT_PARSED` and a `ReviewDecision(VALIDATE,
   FAILED)` stores the findings. Response 200 with the outcome and finding codes.
2. **Approve** (`CATALOG_REVIEWER`): `VALIDATED -> HUMAN_APPROVED`, recording
   `ReviewDecision(APPROVE)` with the approver's subject reference (FR-07, AGT-05).
3. **Reject** (`CATALOG_REVIEWER`): any pre-publish state `-> REJECTED`, with a reason
   code. Terminal.
4. **Publish** (`CATALOG_PUBLISHER`): one `SERIALIZABLE` transaction on the `publisher`
   pool:
   1. lock and re-read the draft; require `HUMAN_APPROVED` and an approver different from
      the publisher;
   2. re-verify the draft's normalization run is `SUCCEEDED` and its units match the
      recorded unit count and content hash (NORM-16);
   3. insert `catalog_version`, its unit references, and an empty `ruleset_version` bound
      to it (NORM-17);
   4. insert an `audit_event` (NORM-18);
   5. mark the previous current catalog version `SUPERSEDED` in `catalog_version_status`
      (append-only status rows; the version row itself never changes);
   6. compare-and-set `current_published` on its `version` (NORM-19, ING-19);
   7. set the draft `PUBLISHED` (compare-and-set), insert `ReviewDecision(PUBLISH)`;
   8. commit. Response 200 with `acknowledgment: PUBLISHED_COMMITTED`, the catalog and
      ruleset version IDs.

   Any conflict (serialization failure, lost compare-and-set) rolls everything back and
   returns 409; nothing is partially published (AC-06, INV-03).

Every draft state change is a compare-and-set on `(draft_id, version)`; a lost race is 409.

## 5. Validation (§9.1, catalog part)

A draft passes when all of these hold; each failure has a fixed finding code:

| Code | Check |
|---|---|
| `RUN_NOT_SUCCEEDED` | The draft's normalization run is `SUCCEEDED`. |
| `UNIT_SCHEMA_INVALID` | Every unit body still validates against `canonical/1`. |
| `LOCATOR_MISSING` | Every unit's `parent_locator` names a unit in the same run. |
| `DUPLICATE_CITATION` | No two units in the draft share a locator. |
| `CURRENT_CONFLICT` | The current published catalog does not already hold a version from the same source and request key with the same content hash. |

Predicate and `FactDefinition` checks wait until rules exist (§1).

## 6. Admin authorization and errors

- A caller is an operator only if its validated principal's tenant equals the configured
  `COMPLY_OPERATOR_TENANT_ID` (human decision 2026-11-25). Unset, blank or malformed means
  every admin call is 403 (fail closed). Customer tenants can never act on the shared
  catalog, whatever roles their tokens claim.
- Roles: `CATALOG_REVIEWER` for validate, approve and reject; `CATALOG_PUBLISHER` for
  publish. A principal holding both may still not publish a draft it approved (SCAN-23,
  separation of duties): 403 `SEPARATION_OF_DUTIES`.
- Responses use the existing `Problems` (RFC 9457) format with fixed codes:
  401 unauthenticated; 403 `NOT_OPERATOR`, `MISSING_ROLE`, `SEPARATION_OF_DUTIES`;
  404 `DRAFT_NOT_FOUND`; 409 `ILLEGAL_TRANSITION`, `CONCURRENT_UPDATE`,
  `PUBLICATION_CONFLICT`; 503 `UNAVAILABLE` when the database is down (never a false 200,
  DEC-ACK). No response or log carries document text, exception messages or credentials
  (OBS-03).

## 7. Data (V7)

- `comply.review_decision` (insert-only), `comply.catalog_version`,
  `comply.catalog_version_unit`, `comply.ruleset_version`, `comply.catalog_version_status`
  (append-only), `comply.current_published` (one row, `version` for compare-and-set).
- `comply.audit_event` already exists (V3); V7 only grants on it.
- Triggers reject `UPDATE`, `DELETE` and `TRUNCATE` on every published table (DATA-11,
  INV-01); `current_published` allows `UPDATE` only of its pointer and `version`.
- The NOLOGIN group role `publisher` already exists (V1). V7 makes it the only role with
  `INSERT` on published tables and `UPDATE` on `current_published` (AGT-29). `api_rw`
  gets `SELECT` on them, plus `INSERT` on `review_decision` and `UPDATE (state, version)`
  on `catalog_draft`. `ingestion_rw` keeps its P2b grants only.
- Retention: `review_decision` and published tables use `POL-REG-EVIDENCE`; a `REJECTED`
  draft's disposition becomes `POL-OPS-ATTEMPT` (closes P2b decision 7).
- The publisher pool reads its credentials from its own secret
  (`COMPLY_PUBLISHER_DB_*`), never from the API pool's.

## 8. Observability (OBS-08)

- Gauges `comply.review.draft.age` (oldest unpublished draft, by `status`) and
  `comply.review.publication.lag` (newest `DRAFT_PARSED` to its publication), via the
  shared `comply-observability` library and its tag guard.
- One span and one `review_action` result log per admin action: action, outcome, reason
  code, draft ID, duration. Subject references are hashed like tenant references.

## 9. Testing

- Unit: state machine (every legal and illegal transition), validator (one test per
  finding code), separation of duties.
- Integration (Testcontainers): publish atomicity (a failure injected at each step leaves
  no partial rows), two concurrent publishes give one 200 and one 409, immutability
  triggers reject `UPDATE`/`DELETE`/`TRUNCATE`, the API role cannot insert published rows,
  only `publisher` can.
- API security: wrong tenant, missing role, separation of duties, operator tenant unset.
- Contract (TEST-17): every admin response, success and error, validates against
  `openapi/admin-catalog.yaml`.
- Tests are named and tagged with their row IDs (TraceabilityIT rule 4); no existing
  assertion is weakened (PROC-04).

## 10. Carry-overs and open items

- Still open, human-owned, recorded in the P3a gate: the SEC-19 secret scan (decision 41),
  DEC-CRED rotation, the three PENDING P1 deviations, the `source_check` disposition, the
  uncommitted `.terraform.lock.hcl` changes.
- P2b final review M-3 (the `OBS07_anExceptionFromTheWork...` assertion): unchanged unless
  the human decides otherwise.
- The other P2b deferred minors stay parked in the P2b ledger and `final-review.md`.
- Pre-deployment items from P2b carry forward unchanged; P3a adds the operator tenant ID
  and the publisher database secret.

## 11. Risks

- `SERIALIZABLE` retries under contention: publishes are rare and human-driven, so P3a
  returns 409 and does not retry.
- Two connection pools in one service: the publisher pool is small (max 2) and used only
  by the publish path.
- Publishing an empty ruleset could be mistaken for "no rules apply": the response and the
  runbook state that P3a rulesets are empty by design until rules exist.
