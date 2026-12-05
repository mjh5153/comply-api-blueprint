# RGW — Rule Governance Workbench: Design Specification

- Date: 2026-12-05
- Status: Approved at Gate A (human, 2026-12-05, "Approve gate A", on 89ff926). The human approved the design in conversation on 2026-12-04/05, section by section
  ("Yes looks right", "Yes", "Yes", "Looks right").
- Source: the human's brief "Comply — AI Rule Proposal & Review Workbench" (given 2026-12-03 with "do after P5b
  verification"; started after the P5b PROC-08 approval on 2026-12-04, a2f59d6).
- Governing documents: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (the umbrella
  spec). This spec narrows it and does not override it. ADR-012 (frontend framework) and ADR-013 (web hosting) are
  part of this spec.
- Workstream: **RGW**, phases `RGW-1` to `RGW-5`. It is separate from the P-phases; P5b is closed.
- Branch: `worktree-comply-crawler-normalizer-scan`.

## 1. Human decisions (2026-12-04/05)

1. **Angular single-page app** (ADR-012). Sign-in stays Identity Platform bearer tokens; no server sessions.
2. **Separate Cloud Run service `comply-web`** serves the built app (ADR-013). The API allows its origin through CORS.
3. **Fixtures now, one dev AI run later.** The UI is built and tested against recorded proposal fixtures. At the RGW-5
   gate, one AI run on one dev draft is asked for separately, to prove the real journey.
4. **Decision history only.** Each draft and proposal shows its own review decisions. A ruleset browser and a global
   audit screen are out of scope.
5. **No If-Match.** Draft and proposal commands stay unchanged. The server's state checks and version compare-and-set
   already refuse a stale or conflicting command; the UI reloads and explains.
6. **No manual rule authoring, editing or regeneration from the UI** (brief §6). The existing
   `POST …/ai-proposals` (start a run) is not called by the UI.

## 2. Verified current state (a2f59d6)

| Area | Fact | Where |
|---|---|---|
| Draft commands | POST `validate`, `approve`, `reject`, `publish` under `/v1/admin/catalog-drafts/{draftId}` | `AdminCatalogDraftController`, `openapi/admin-catalog.yaml` |
| Proposal routes | POST `…/ai-proposals` (start a run), GET `…/ai-proposals` (all proposals with full body and findings, unpaged), POST `…/{proposalId}/accept` and `…/reject` | `AdminAiProposalController` |
| Missing reads | List drafts, one draft, one proposal with its cited source text | — |
| Draft states | `DRAFT_PARSED`, `DRAFT_AI_PROPOSED`, `VALIDATED`, `HUMAN_APPROVED`, `PUBLISHED`, `SUPERSEDED`, `WITHDRAWN`, `REJECTED` | V6 `catalog_draft`, `DraftTransition` |
| Proposal states | `AI_PROPOSED`, `VERIFIER_FAILED`, `ACCEPTED`, `REJECTED`; body immutable; version compare-and-set on decide | V8 `rule_proposal`, `ProposalReviewService` |
| Proposal body | `predicate` (AST), `requiredFacts`, `ambiguities` (≤ 5), `confidence` {`predicate`, `citation`} LOW/MEDIUM/HIGH, `supportingLocators` (1–10), `unitLocator` | `rule-proposal/1` schema |
| Source text | `normalized_unit` (`run_id`, `locator`) primary key, `body` jsonb | V6 |
| Model metadata | `inference_run.model_id`, `prompt_version`; no prompt or raw response is stored | V8 |
| Decisions | `review_decision` (action, outcome, role, subject ref, reason, findings, time; `proposal_id` for proposal decisions) | V7, V8 |
| Roles | `CATALOG_REVIEWER`: validate, approve, reject, accept/reject proposal. `CATALOG_PUBLISHER`: publish. Publisher ≠ approver (`SEPARATION_OF_DUTIES`) | `ReviewAction`, `PublicationService` |
| Errors | `NOT_OPERATOR`, `MISSING_ROLE`, `SEPARATION_OF_DUTIES`, `DRAFT_NOT_FOUND`, `ILLEGAL_TRANSITION`, `CONCURRENT_UPDATE`, `PUBLICATION_CONFLICT`, `UNAVAILABLE`, `PROPOSAL_NOT_FOUND`, `FEATURE_DISABLED`, as `application/problem+json` | `ReviewErrorCode` |
| Identity | Identity Platform ID tokens as bearer; operators in the operator tenant; `/v1/me` returns subject ref and roles | ADR-004, `MeController`, `OperatorAccess` |
| Frontend, CORS, static files | None | — |
| Paging | No API pages anything yet | `openapi/*.yaml` |
| Dev data | 4 published drafts, 0 proposals (AI proposals off) | P5b evidence |

## 3. Requirements

New rows go into the umbrella register (Appendix A, new subsection "A.x Rule Governance Workbench (RGW)") with quote
`(session decision)` and spec § `RGW`. `Phase.ORDER` gains `RGW-1` … `RGW-5` after `P5b`. UI rows use verification
`P`: the traceability tool reads Java tests only, so they are proven by evidence records of Playwright runs.

| ID | Phase | Requirement | Verification |
|---|---|---|---|
| RGW-API-01 | RGW-1 | `GET /v1/admin/catalog-drafts` lists draft summaries, filtered by `state`, newest first then `draftId`, keyset cursor, `limit` default 25, max 100. | T |
| RGW-API-02 | RGW-1 | `GET /v1/admin/catalog-drafts/{draftId}` returns the summary, the latest validation outcome and findings, and the draft's decision history. | T |
| RGW-API-03 | RGW-1 | `GET …/ai-proposals?view=summary` returns paged proposal summaries ordered by `unitLocator`, filtered by `status`; the response without `view` is unchanged. | T |
| RGW-API-04 | RGW-1 | `GET …/ai-proposals/{proposalId}` returns the body, findings, the stored `normalized_unit` bodies for `unitLocator` and each supporting locator, decision history, and `modelId`/`promptVersion`; no prompt, model output or storage URL. | T |
| RGW-API-05 | RGW-1 | The new reads require `CATALOG_REVIEWER` or `CATALOG_PUBLISHER` in the operator tenant; a tenant user gets 403; an unknown ID, or a proposal ID under another draft, gets the same 404. | T |
| RGW-API-06 | RGW-1 | Each read runs a bounded number of queries regardless of page size (no N+1). | T |
| RGW-API-07 | RGW-1 | The new reads send `Cache-Control: no-store`. | T |
| RGW-API-08 | RGW-1 | The API allows cross-origin requests only from exact origins in `COMPLY_WEB_ORIGINS` (default empty), with `Authorization` and `Content-Type`, and no credentials. | T |
| RGW-WEB-01 | RGW-2 | `web/` builds, lints and unit-tests in CI; lint forbids `innerHTML` bindings and `bypassSecurityTrust*`. | P |
| RGW-WEB-02 | RGW-2 | Operators sign in to the operator tenant with the Firebase Auth JS SDK; the ID token stays in memory and is never logged or stored in web storage. | P |
| RGW-WEB-03 | RGW-2 | `comply-web` sends the CSP and headers of §6 and the cache rules of §7. | P |
| RGW-UX-01 | RGW-3 | An operator finds drafts and their proposals without knowing any ID. | P |
| RGW-UX-02 | RGW-3 | The workbench shows cited source text beside the proposal (readable predicate tree, raw AST toggle, facts, ambiguities, both confidences, verifier findings); no confidence sorting, no bulk accept, accept disabled until the source panel has been opened. | P |
| RGW-UX-03 | RGW-3 | Accept, and reject with a reason code, through the existing commands; the decision and history are shown only after the server confirms. | P |
| RGW-UX-04 | RGW-4 | Validate, approve, reject and publish are offered only when state and roles allow; conflicts reload and explain; publish and draft reject need confirmation; separation of duties is explained. | P |
| RGW-UX-05 | RGW-4 | The journey passes axe (WCAG 2.2 AA) with no violations and works by keyboard alone. | P |
| RGW-TF-01 | RGW-5 | Terraform defines `comply-web` (own service account, no secrets, scale to zero) and the API's `COMPLY_WEB_ORIGINS`. | T |
| RGW-OPS-01 | RGW-5 | On dev, one approved AI run on one draft is reviewed and published through the UI by two operators, recorded in evidence. | P |

## 4. Architecture

```
Browser ──HTTPS──► comply-web (Cloud Run, unprivileged nginx, static Angular build)
   │
   └──HTTPS, Bearer ID token──► comply-api (existing)
                                  ├─ new read endpoints (RGW-1)
                                  └─ existing draft and proposal commands
Identity Platform (operator tenant) ◄── Firebase Auth JS SDK in the browser
```

- `web/` at the repo root, outside the Maven reactor: an Angular workspace with `npm ci`, lint, unit tests, build and
  Playwright. A CI job is appended to `.github/workflows/ci.yml`. The Java build is unchanged.
- Angular structure: `core/` (auth, interceptor, generated API client, error mapping), `features/drafts`,
  `features/proposals` (queue, workbench), `features/publication`, `shared/ui` (a few accessible building blocks on
  Angular Material/CDK). Signals-based services per feature; no global store.
- The API client is generated from `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`.
- Versions: Angular, Angular Material, Node and the Firebase JS SDK are pinned in the RGW-2 plan to the current
  supported releases from their official release pages. Nothing is chosen from memory.

## 5. Read API (RGW-1)

All routes are under `/v1/admin`, are global catalog resources (no tenant ID), and use the existing problem format.

| Route | Returns |
|---|---|
| `GET /catalog-drafts?state=&cursor=&limit=` | `draftId`, `state`, `version`, `createdAt`; run `sourceId`, `requestKey`, `parserId`, `unitCount`, `sourcePublished`, `editionNote`; proposal counts by status. One grouped count query. |
| `GET /catalog-drafts/{draftId}` | The summary, latest `VALIDATE` outcome and findings, and decision history (action, outcome, role, subject ref, reason, time), unpaged. |
| `GET /catalog-drafts/{draftId}/ai-proposals?view=summary&status=&cursor=&limit=` | `proposalId`, `unitLocator`, `status`, `confidence`, `findingCount`, `stagedAt`, by `unitLocator`. |
| `GET /catalog-drafts/{draftId}/ai-proposals/{proposalId}` | Body, findings, cited units (`locator`, `kind`, `body` for `unitLocator` and each supporting locator, from the draft's run), decision history, `modelId`, `promptVersion`. |

- Layers: controller → read service in `comply-core` behind a port → JDBC projection in `comply-adapters` → DTO
  records. No entity is serialized.
- The cursor is opaque (base64 of the last sort key). An invalid cursor is 400.
- Index: `rule_proposal (draft_id, unit_locator)` is added only if `EXPLAIN` on a fixture with ≥ 15,000 proposals shows
  a sequential scan; the plan records the result. Units are read by their primary key.
- CORS is configured in the API's web security config from `COMPLY_WEB_ORIGINS`.

## 6. Reviewer journey and workbench (RGW-3, RGW-4)

Journey: drafts → draft detail → proposal queue (undecided by default) → workbench (accept or reject, then next
undecided) → back to the draft: validate → approve → a different operator publishes.

Workbench (`/drafts/{draftId}/proposals/{proposalId}`):

- **Left, source evidence:** the unit's stored text, then each supporting unit's text, as plain text with locator,
  source ID and edition.
- **Right, AI proposal:** the predicate as a readable tree using the real node and fact names, a raw AST JSON toggle,
  required facts, each ambiguity in full, the two confidences as separate labels, verifier findings above the buttons,
  and a `VERIFIER_FAILED` banner when that applies.
- **Footer:** Accept; Reject with a reason (`NOT_ENTAILED`, `CITATION_WRONG`, `LOGIC_ERROR`, `OUT_OF_SCOPE`, `OTHER`);
  decision history.
- **Against automation bias:** no confidence sort or preselection, no bulk accept, accept disabled until the source
  panel has been opened.

Actions come from server state plus `/v1/me` roles; the browser has no state machine of its own. After every command,
the item is reloaded. While a command is in flight its button is disabled; nothing shows success before the response.

| Server result | UI |
|---|---|
| `ILLEGAL_TRANSITION`, `CONCURRENT_UPDATE`, `PUBLICATION_CONFLICT` | Reload; "This item changed since you opened it. It is now X." |
| `SEPARATION_OF_DUTIES` | "A different operator must publish this draft." |
| `FEATURE_DISABLED` | "AI proposals are off in this environment." |
| 401 | One silent token refresh, then sign-in. |

Publish and draft reject need a confirmation dialog naming the draft and the consequence. Accessibility: WCAG 2.2 AA,
keyboard `j`/`k` between proposals, no single-key accept, focus moved to the result after each action.

## 7. Security, caching and cost

Threat model:

| Threat | Control |
|---|---|
| Token theft or misuse | API verifies signature, audience, tenant and anonymous provider (existing). Token in memory only. |
| XSS from source or model text | Angular escaping only; lint bans `innerHTML` and `bypassSecurityTrust*`. CSP: `default-src 'self'`; `connect-src 'self'` plus the API origin and Identity Toolkit/Secure Token endpoints; no inline script; `frame-ancestors 'none'`. Also `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`. |
| Cross-origin abuse | Exact-origin CORS, no credentials; bearer auth, so no CSRF surface. |
| Object- or function-level access | Every read and command checked on the server; RGW-API-05 tests. |
| Unsafe links | Only `https` URLs from the source registry become links. |
| Prompt injection | The UI calls no model; crawled text is only displayed. |
| Sensitive exposure | No prompts, model output or storage URLs in responses; no tokens in logs. |

| Data | Caching |
|---|---|
| Hashed static files | `Cache-Control: public, max-age=31536000, immutable` |
| `index.html` | `no-cache` |
| API reads | `no-store` |
| In the app | Per-feature Signals services; reload after each command |

Cost: `comply-web` scales to zero, 128 MiB, no database connections; marginal cost is near zero at operator volume.
The ADR-011 connection budget is unchanged (no new database consumer). The only new spend is the one dev AI run
(decision 3), approved separately. The RGW-5 evidence holds a cost table with its assumptions.

## 8. Testing

- API: Testcontainers ITs per route: happy path, 403 tenant user, 404 unknown and cross-draft, `limit` cap, cursor
  stability across inserts, `no-store`, CORS allowed and refused origins, and a query-count assertion.
- UI: Angular unit tests with the framework's default runner.
- End to end: Playwright against the local API on Testcontainers with fixture proposals (no Vertex calls): the full
  journey, both conflict cases, separation of duties, and an axe scan.
- Before each gate: a security pass and an accessibility pass; findings go in that phase's evidence.

## 9. Phases

Each phase ends at a human gate (PROC-08) with an evidence file `docs/superpowers/evidence/RGW-<n>-gate.md`.

| Phase | Delivers |
|---|---|
| RGW-1 | Register rows, `Phase.ORDER`, README Planned row; read API, OpenAPI, CORS config |
| RGW-2 | `web/` foundation: shell, sign-in, generated client, error handling, CI job, nginx image with CSP |
| RGW-3 | Drafts, proposal queue, workbench, accept and reject |
| RGW-4 | Validate, approve, reject and publish flows; conflicts; accessibility |
| RGW-5 | Hardening; Terraform for `comply-web` and `COMPLY_WEB_ORIGINS`; then, each separately approved: dev deploy, and one AI run on one dev draft reviewed through the UI |

No `terraform apply`, deploy or AI run happens without its own approval.

## 10. Out of scope

Manual rule authoring or editing; regeneration from the UI; ruleset browser; global audit screen; crawler, normalizer
and scan screens; If-Match on commands; new roles; production deployment.

## 11. Risks and open items

- The real journey is proven only at RGW-5 (decision 3); fixtures must follow the `rule-proposal/1` schema and are
  validated against it in tests.
- Releasing the UI and API separately means the UI must tolerate an API one release behind; the client is generated
  from the committed OpenAPI file, and RGW-2 adds a check that the generated client is current.
- The operator tenant must allow the `comply-web` domain as an authorized domain for sign-in; this is a dev
  configuration step in RGW-5.
