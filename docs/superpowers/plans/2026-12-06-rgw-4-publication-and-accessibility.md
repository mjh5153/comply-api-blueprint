# RGW-4 — Rule Governance Workbench publication journey and accessibility Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- On the draft page, an operator validates, approves, rejects and publishes a draft through the existing commands. Each command is offered only when the draft's state and the operator's roles allow it, and the page says why any other command is not offered (RGW-UX-04).
- Publish and draft reject need a confirmation dialog that names the draft and the consequence. Separation of duties is explained before the operator tries: the operator who approved a draft is not offered publish (RGW-UX-04).
- A conflict reloads the draft and names the state it is in now. A status or state this release does not know shows as its code, never as "undefined" (RGW-UX-04).
- The whole journey, from the drafts list to a published draft, works by keyboard alone and passes axe (WCAG 2.0, 2.1 and 2.2, A and AA) with no violations. It runs in Playwright against the real API on Testcontainers, with a scripted model and only Google sign-in mocked (RGW-UX-05).
- The RGW-3 open items tagged RGW-4 close: the single-key shortcut that could not be turned off, focus lost after a link, the disabled Accept leaving the tab order, the missing role explanation, the unknown-code "undefined", the own unit chosen by position, the missing "Back to the draft" link and the untested D5 reset.
- Everything is proven on one machine. Nothing is planned, applied, pushed or deployed. A new CI job is appended; it first runs when the branch is pushed, which this plan does not do.

**Architecture:**
- `core/api/ComplyApi` gains `validateDraft`, `approveDraft`, `publishDraft` (no body) and `rejectDraft(draftId, reason)` (body `{reason}`), each returning `Observable<ReviewResponse>`. The OpenAPI contract does not change.
- `shared/ui/labels.ts` gains `DRAFT_REJECT_REASONS`, `VALIDATION_FINDING_LABELS` and the fallbacks `draftStateLabel`, `proposalStatusLabel` and `validationFindingLabel`, which return the code itself when it has no label.
- `shared/ui/ConfirmDialog`: a Material dialog with `role="alertdialog"`, Cancel first and focused, that closes with `true` only from the confirming button.
- `features/drafts`:
  - `draftActions(state, me, history)`: a pure function that mirrors the server's rules to decide what to offer, and returns the notes that explain the rest;
  - `PublicationStore`, provided per draft page: one command at a time, no optimistic state, the draft read again after every command, and a `PublicationResult` with the message and any validation findings;
  - `DraftPage` gains the command panel, the reject reasons, the dialogs and focus on the result.
- `features/proposals`: `QueuePage` handles `j`/`k` only when a proposal row has focus, and says when the draft cannot be read. `WorkbenchPage` keeps Accept focusable while disabled, focuses its heading on moving to another proposal, orders the own unit by locator, names the reviewer role and links back to the draft.
- `App` (the shell) moves focus to `main` after a navigation that left focus on `body`.
- `platform/comply-api` test sources: `ReviewJourneyServer` runs the API on 127.0.0.1:8092 against one PostgreSQL container, with AI proposals on and `ScriptedModelGateway` in place of Vertex, and a seed endpoint on 127.0.0.1:8093. The `comply-journey` Maven profile starts it.
- `web/e2e-journey`: Playwright tests against that API and the locally built nginx image, with an axe scan of each screen. `web/e2e/fakes.ts` exposes the identity fakes on their own.
- `.github/workflows/ci.yml`: a new job `web-journey`, appended.

**Tech Stack:** unchanged from RGW-3. Angular 22.3.2 (standalone, zoneless, OnPush, signals), Angular Material/CDK 22.3.2 (now also `MatDialog`), Firebase JS SDK 13.4.0, RxJS 7.8.2, TypeScript 6.0.3, Vitest through `ng test`, ESLint 10.16.0 with angular-eslint 22.8.0, Playwright 1.65.2 (Chromium), nginx-unprivileged 1.30.6. One new dev dependency: `@axe-core/playwright` 4.14.1, exact, which brings `axe-core` 4.14.1. Java side: Spring Boot test profile, Testcontainers PostgreSQL through `ApiTestDatabase`, `exec-maven-plugin` 3.5.0 (already used by the `comply-load` profile).

**Specs:**
- This work: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md`:
  - §3 rows RGW-UX-04 and RGW-UX-05;
  - §6 (journey, results table, confirmation dialogs, accessibility);
  - §8 (end to end against the local API on Testcontainers with fixture proposals, both conflict cases, separation of duties, an axe scan; security and accessibility passes);
  - §9 (RGW-4 scope).
  - Gate A was approved on 2026-12-05 and recorded in a8218ea.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs. Register rows RGW-UX-04 and RGW-UX-05 are in section A.24, with verification `P`.
- RGW-3 carry items: `docs/superpowers/evidence/RGW-3-gate.md` §8 and §11, "Still open", items marked RGW-4.
- The Gate B decisions below amend the RGW spec once approved.

**Status:** Approved at Gate B (human, 2026-12-06, "Approve gate b and build subagent-driven", on b5d1996), with D1–D12 as written.

## Decisions for Gate B

These came out of a planning spike: the RGW-3 `web/` workspace and a detached copy of the repository at e061b43, both in the session scratchpad, extended, linted, unit-tested, built into the nginx image and run under Playwright, both against the fakes and against the real API. Every code block below comes from that spike, which passes 78 unit tests in 19 files, 18 Playwright tests against the fakes, 6 Playwright tests against the real API with axe, `lint` and `lint:rules`. The initial bundle is 616.06 kB raw (144.34 kB transferred), under the 700 kB warning. D2, D3, D6, D7, D8 and D9 add detail the approved spec does not have, so they need a human answer.

1. **D1: scope.**
   - In: draft validate, approve, reject and publish on the draft page; the confirmation dialogs; the separation-of-duties explanation; the label fallbacks; the RGW-3 accessibility and carry items tagged RGW-4; the real-API Playwright journey with axe; an appended CI job for it.
   - Out, to RGW-5: everything in the cloud (Terraform for `comply-web`, `COMPLY_WEB_ORIGINS`, image registry and signing, the dev deploy, the one dev AI run), and the RGW-5 hardening items (a tab left open across a deploy, reCAPTCHA hosts in the CSP).
   - The server does not change. No Java production code, migration or OpenAPI change; `api:check` still passes.
2. **D2: which draft commands are offered.** `draftActions` mirrors the server only to decide what to show; the server checks every command again.
   - A reviewer (`CATALOG_REVIEWER`) may validate a `DRAFT_PARSED` or `DRAFT_AI_PROPOSED` draft, approve a `VALIDATED` one, and reject any of `DRAFT_PARSED`, `DRAFT_AI_PROPOSED`, `VALIDATED` and `HUMAN_APPROVED`.
   - A publisher (`CATALOG_PUBLISHER`) may publish a `HUMAN_APPROVED` draft, unless the latest successful `APPROVE` in the draft's history is their own.
   - Notes explain what is not offered: "This draft is closed; no command applies to it.", "Validating, approving and rejecting a draft need the catalog reviewer role.", "Publishing needs the catalog publisher role." and "You approved this draft. A different operator must publish it."
   - Validate and approve need no confirmation (the spec asks for one only on publish and draft reject).
   - Draft reject needs one of `SOURCE_DEFECT`, `PARSER_DEFECT`, `SUPERSEDED_BY_NEWER_DRAFT`, `OUT_OF_SCOPE` and `OTHER`, as radio buttons with none checked at first. "Reject draft…" stays disabled until one is chosen.
3. **D3: results and conflicts.**
   - As in the workbench: one command at a time, nothing shown as done before the answer, and the draft read again after every command, success or failure. A late answer after the page has moved on is dropped.
   - Success: "Draft validated.", "Draft approved.", "Draft published." or "Draft rejected." Focus moves to the result.
   - Validation that does not pass answers 200 with outcome `FAILED`. The page says "The draft did not pass validation and stays as it was." and lists each finding in words with its code.
   - A conflict says "This item changed since you opened it. It is now <state label>." with the state just read.
   - `403 SEPARATION_OF_DUTIES` shows the existing "A different operator must publish this draft."
4. **D4: the confirmation dialogs.**
   - Publish: title "Publish the draft of <source ID>?", text "It becomes a new version of the shared catalog with its accepted rules, and any earlier published draft of this source is superseded. Publishing cannot be undone.", button "Publish draft". The opening button is "Publish draft…".
   - Draft reject: title "Reject the draft of <source ID>?", text "The draft closes with the reason "<reason label>" and can never be published.", button "Reject draft". The opening button is "Reject draft…".
   - `role="alertdialog"`. Cancel comes first and takes focus, so Enter or Escape never confirms by accident. Escape cancels and sends nothing. Focus returns to the opening button.
5. **D5: label fallbacks.** A draft state, proposal status or validation finding code this release does not know is shown as the code itself. This closes the RGW-3 "undefined" item.
6. **D6: the RGW-3 accessibility items.**
   - **`j`/`k` act only when a proposal row has focus** (WCAG 2.1.4, single-key shortcuts must be off or active only on focus). From anywhere else on the page they do nothing. This changes RGW-3 D4, where `j` from anywhere focused the first row; one Playwright assertion changes for it (D11).
   - **Accept stays focusable while disabled** (`disabledInteractive`, so `aria-disabled="true"` instead of `disabled`). Its hint "Open the source text before accepting." is announced through `aria-describedby`, and a click sends nothing. One unit assertion changes for it (D11).
   - **Focus after navigation.** Moving to another proposal focuses the workbench heading. When a pressed link leaves with its page and focus falls to `body`, the app shell moves focus to `main`, so Tab continues in the new page. It does not take focus on the first page, nor from an element that still has it.
   - **Target size** (WCAG 2.5.8): the draft page's count links are at least 24px tall. axe found this in the spike.
   - The workbench says "Accepting and rejecting proposals need the catalog reviewer role." when the role is missing; the own unit is found by locator, not position; the end of the queue links back to the draft (closes the RGW-3 D1 deviation); the queue shows an alert when the draft cannot be read.
7. **D7: the real-API journey.**
   - `ReviewJourneyServer` (comply-api test sources, `@Implements` RGW-UX-04 and RGW-UX-05, as `LoadHarness` is for the worker) starts one PostgreSQL container through `ApiTestDatabase`, and the API under the `test` profile on 127.0.0.1:8092 with `comply.ai.proposals.enabled=true`, `AiTestConfiguration` and `COMPLY_WEB_ORIGINS=http://localhost:8082`.
   - `POST http://127.0.0.1:8093/drafts` makes a fresh NIST draft with `ReviewSeeds`, scripts `ScriptedModelGateway` (impact `NEW`, one proposal for `nist:ac-1`, verifier `PASS`) and runs the API's own `/ai-proposals` endpoint, so the proposal is a real `rule-proposal/1` record. It answers `{"draftId", "proposalId"}`. Seeds run one at a time. No Vertex call.
   - The `comply-journey` profile binds `exec:java` to `test-compile` in comply-api only. Playwright cannot start it (Maven owns the classpath), so the first `webServer` entry only checks `/health`.
   - The browser runs the real nginx image with `COMPLY_API_ORIGIN=http://localhost:8092`, so the served CSP and the API's CORS preflight are both real. Google sign-in is mocked by the existing identity fakes. Each API request is continued with the bearer replaced by the API test profile's `test:<tenant>:<subject>:<roles>`.
   - Limit: the API does not verify a Firebase token here; that path is tested by the RGW-1 ITs and in the RGW-5 dev deploy.
   - Six tests: the full journey by keyboard with two operators; a proposal decided meanwhile; a draft changed meanwhile; the approver cannot publish (the page says why and the API answers `403 SEPARATION_OF_DUTIES`); a keyboard draft reject; the sign-in page and the drafts list.
8. **D8: axe.**
   - New dev dependency `@axe-core/playwright` 4.14.1, exact (`axe-core` 4.14.1 with it; both MPL-2.0). It runs only in Playwright and is not in the image.
   - Tags `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`, over the whole page; the test fails on any violation and lists its rule and targets.
   - Scanned: sign-in, the drafts list, the draft page in each state, the queue, the workbench with the source closed and open, and both dialogs.
   - axe checks only what can be automated; the manual pass stays in the evidence.
9. **D9: CI.** `.github/workflows/ci.yml` is append-only; a new job `web-journey` is appended after the last line and no existing line changes. It starts the journey API, builds the image, runs `e2e:journey` and uploads the report and the API log on failure. `permissions: contents: read`; everything binds to localhost; nothing is pushed. It cannot run until the branch is pushed; locally it is checked by parsing the YAML.
10. **D10: test layers.**
    - New unit tests: the app shell, `draftActions`, `PublicationStore`, `DraftPage`, `ConfirmDialog`, `QueuePage` and the label fallbacks. This closes the RGW-3 D12 gap for the queue; the drafts list is still covered by Playwright only.
    - The fake Playwright suite stays at 18 tests; the real-API journey adds 6.
11. **D11: PROC-04, changed assertions.** None is removed or loosened in intent; each is listed in Task 4 and in the evidence:
    - `e2e/review.spec.ts`: the first `j` is pressed on the "Awaiting review (2)" filter link and must leave it focused; the first row is then focused directly (D6).
    - `e2e/review.spec.ts`: `expect(fakes.commands)` becomes `await expect.poll(() => fakes.commands)` twice (the RGW-3 race).
    - `workbench-page.spec.ts`: `button('Accept proposal')?.disabled` toBe `true`/`false` becomes `acceptDisabled()`, which requires the native `disabled` to be `false` and reads `aria-disabled` (D6).
12. **D12: commits.** Seven tasks, one or more local commits each, on `worktree-comply-crawler-normalizer-scan`.

## Global Constraints

### Code rules

- **Requirement IDs in Java.** No Java test is added. `ReviewJourneyServer` carries `@Implements({"RGW-UX-04", "RGW-UX-05"})` on the class.
- **Requirement IDs in web tests.** `web/` is not scanned by the traceability check. Each spec title still starts with the ID(s) without hyphens (`RGWUX04 …`), so the evidence can name it.
- **Implements markers.**
  - Each new or changed web source file that implements a row carries a first-line `// implements: …` comment, as the code blocks show. Templates, styles and spec files carry none.
  - The `comply-journey` profile carries `<!-- implements: RGW-UX-04, RGW-UX-05 -->`; the CI job carries `# implements: RGW-UX-04, RGW-UX-05`.
- **Angular style.**
  - Standalone components only, `ChangeDetectionStrategy.OnPush` (lint-enforced), signals for state, and `inject()` instead of constructor parameters.
  - Selector prefix `app`. Templates use interpolation only.
  - No `console`, no `innerHTML`, no `bypassSecurityTrust*`.
- **One new dependency.** `package.json` gains `"@axe-core/playwright": "4.14.1"` in `devDependencies` and the script `e2e:journey`; `package-lock.json` gains only `node_modules/@axe-core/playwright` and `node_modules/axe-core`, both 4.14.1. Nothing else in either file changes.

### Architecture rules

- `core/` holds code shared across features; `shared/` holds UI and data helpers used by more than one feature; `features/` holds one folder per screen area. Nothing under `core/` or `shared/` imports from `features/`.
- Only `ComplyApi` builds API URLs. Only `FirebaseIdentityClient` imports `firebase/*`.
- The browser has no state machine of its own. It offers a command only when the server's state and the `/v1/me` roles allow it, and the server decides.
- No token or `Me` value is ever written to `localStorage`, `sessionStorage`, IndexedDB, cookies, the URL or the console.
- Source and proposal text from the API is untrusted. It is shown by interpolation only, and never as HTML or a link.
- `ReviewJourneyServer` lives in test sources only and runs only under the `comply-journey` profile. It is not in any packaged jar or image.

### Safety

- **Network.**
  - The fake Playwright suite is unchanged: no host other than `localhost`, the CSP as the control, the fake API at `http://localhost:9`.
  - The journey talks only to `localhost:8082` (the image), `localhost:8092` and `127.0.0.1:8092` (the API) and `127.0.0.1:8093` (seeds). Both Java servers bind to 127.0.0.1 only. Identity Toolkit and Secure Token are mocked with `page.route`.
  - Testcontainers uses the same PostgreSQL image as the existing ITs. No Vertex call: the model is `ScriptedModelGateway`.
  - `npm install` contacts the npm registry once, in Task 6, to add the one dependency. No test does.
  - No live-authority crawling, and sources are never downloaded again.
- **Cloud.** The P5b deploy approval does not cover this plan. No `terraform`, no `gcloud`, no GCP authentication, no image push, no deploy.
- **Credentials.** Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Fakes are the literal strings `fake-api-key`, `operators-e2e`, `not-a-real-password`, generated fake JWTs and the test profile's `test:<tenant>:<subject>:<roles>` bearers. New gitleaks allowlist entries need a human decision.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. The root `Readme.md` is not edited.
- **`.github/workflows/ci.yml` is append-only.** Task 6 appends one job after line 215; `git diff` of that file shows only added lines at its end.
- **Git.**
  - Make local commits for each task on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json`, `.superpowers/`, `ops/p5b/__pycache__/`, `web/.vscode/`, `web/node_modules/`, `web/dist/`, `web/.angular/`, `web/playwright-report/`, `web/test-results/`, `web/playwright-report-journey/`, `web/test-results-journey/` or `journey-server.log`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own (the command guard refuses compound git commands).
- **Never weaken a test (PROC-04).** The only changed assertions are the D11 list, made in Task 4. Report any other change to an existing test, and list it in the evidence (Task 7).
- **Shell.** Never `cd` in a command. Run npm with `npm --prefix web …` from the worktree root. Use literal paths, never shell variables, inside paths. Quote globs in zsh.
- **Code blocks** show each new or changed file in full, exactly as it was verified in the spike. Copy them verbatim. The two appends (the Maven profile and the CI job) are shown as the exact text to add.

### Build commands

Run from the worktree root. Check `pgrep -fl java | grep plexus-classworlds` first, and never run two Maven builds at once. The journey API is a Maven process too: stop it before a full Java build.

- Java normal (Task 5): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-3`
- Java gate (Task 7 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-4 -Dcomply.gate=true`
- Journey API (Tasks 5 to 7), run in the background, sandbox off: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -Pcomply-journey test-compile -DskipTests`
  - Ready when `curl -fsS http://127.0.0.1:8093/health` prints `{}` (allow up to 5 minutes on a cold build).
  - Stop it by stopping that background task, or with `pkill -f Pcomply-journey`. Check with `pgrep -fl Pcomply-journey` that nothing is left.
- Web, all from the worktree root:
  - `npm --prefix web ci`
  - `npm --prefix web run api:check`
  - `npm --prefix web run lint`
  - `npm --prefix web run lint:rules`
  - `npm --prefix web test`
  - `npm --prefix web run build`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:journey` (needs the journey API and the image)
- npm, Docker, Playwright and the journey API need the sandbox off (`dangerouslyDisableSandbox: true`) in this harness.
- `api:check` must run from the worktree copy of `web/`: it reads `../platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`.

### Fixed values

- Draft page buttons: "Validate draft", "Approve draft", "Reject draft…", "Publish draft…"; dialog buttons "Cancel", then "Reject draft" or "Publish draft".
- Messages:
  - success: "Draft validated." / "Draft approved." / "Draft published." / "Draft rejected.";
  - validation not passed: "The draft did not pass validation and stays as it was.";
  - conflict: "This item changed since you opened it. It is now <state label>." (draft page), unchanged on the workbench;
  - separation of duties (server): "A different operator must publish this draft.";
  - notes: "This draft is closed; no command applies to it.", "Validating, approving and rejecting a draft need the catalog reviewer role.", "Publishing needs the catalog publisher role.", "You approved this draft. A different operator must publish it.";
  - workbench role note: "Accepting and rejecting proposals need the catalog reviewer role.";
  - workbench end of queue: "All proposals in this draft are decided." with the link "Back to the draft".
- Draft reject reasons, in order: `SOURCE_DEFECT` "The source document is defective", `PARSER_DEFECT` "The source was parsed wrongly", `SUPERSEDED_BY_NEWER_DRAFT` "A newer draft replaces this one", `OUT_OF_SCOPE` "Out of scope", `OTHER` "Other".
- axe tags: `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`.
- Journey:
  - API `127.0.0.1:8092` (the browser uses `http://localhost:8092`), seeds `127.0.0.1:8093`, web image on port `8082` as container `comply-web-journey`, image tag `comply-web:e2e`;
  - operator tenant `0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a` (`ApiTestDatabase.OPERATOR_TENANT`);
  - operators `reviewer-1` (`CATALOG_REVIEWER`, `CATALOG_PUBLISHER`), `reviewer-2` (`CATALOG_REVIEWER`), `publisher-1` (`CATALOG_PUBLISHER`); the seeder is `journey-seeder` (`CATALOG_REVIEWER`);
  - report folder `web/playwright-report-journey`, results folder `web/test-results-journey`.
- Playwright against the fakes: port 8081, fake API `http://localhost:9`, fake tenant `operators-e2e` (unchanged).

---

### Task 1: Draft commands in ComplyApi, and labels with fallbacks

**Files:**
- Modify: `web/src/app/core/api/comply-api.ts`
- Modify: `web/src/app/core/api/comply-api.spec.ts`
- Modify: `web/src/app/shared/ui/labels.ts`
- Create: `web/src/app/shared/ui/labels.spec.ts`
- Modify: `web/src/app/features/proposals/review-store.ts`
- Modify: `web/src/app/features/proposals/review-store.spec.ts`
- Modify: `web/src/app/features/drafts/drafts-page.ts`
- Modify: `web/src/app/features/drafts/drafts-page.html`

**Interfaces:**
- Consumes: the RGW-3 `ComplyApi`, `labels.ts`, `ReviewStore`, `DraftsPage`, and the generated types `ReviewResponse`, `RejectRequest`.
- Produces:
  - `type DraftState = ReviewResponse['state']`, `type ValidationFinding = ReviewResponse['findings'][number]`;
  - `ComplyApi.validateDraft(draftId)`, `approveDraft(draftId)`, `publishDraft(draftId)`, `rejectDraft(draftId, reason: RejectReason)`, each `Observable<ReviewResponse>`;
  - `DRAFT_REJECT_REASONS: readonly {code: RejectReason; label: string}[]`, `VALIDATION_FINDING_LABELS`;
  - `draftStateLabel(state: string)`, `proposalStatusLabel(status: string)`, `validationFindingLabel(code: string)`, each `string`; `rejectReasonLabel` now searches both reason lists.

- [ ] **Step 1: Write the failing tests**

Replace `web/src/app/core/api/comply-api.spec.ts` with:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { ComplyApi } from './comply-api';

const API = 'https://api.example.test';
const DRAFTS = `${API}/v1/admin/catalog-drafts`;

describe('ComplyApi', () => {
  let api: ComplyApi;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    api = TestBed.inject(ComplyApi);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  it('RGWUX01 reads one draft by its ID', async () => {
    const result = firstValueFrom(api.getDraft('d-1'));
    const request = backend.expectOne(`${DRAFTS}/d-1`);
    expect(request.request.method).toBe('GET');
    request.flush({ ok: 1 });
    await expect(result).resolves.toEqual({ ok: 1 });
  });

  it('RGWUX01 always asks for the summary view and passes only the filters given', async () => {
    const first = firstValueFrom(api.listProposals('d-1', { status: 'AI_PROPOSED', limit: 25 }));
    const request = backend.expectOne((r) => r.url === `${DRAFTS}/d-1/ai-proposals`);
    expect(request.request.params.keys().sort()).toEqual(['limit', 'status', 'view']);
    expect(request.request.params.get('view')).toBe('summary');
    expect(request.request.params.get('status')).toBe('AI_PROPOSED');
    expect(request.request.params.get('limit')).toBe('25');
    request.flush({ draftId: 'd-1', items: [], nextCursor: null });
    await first;

    const all = firstValueFrom(api.listProposals('d-1'));
    const plain = backend.expectOne((r) => r.url === `${DRAFTS}/d-1/ai-proposals`);
    expect(plain.request.params.keys()).toEqual(['view']);
    plain.flush({ draftId: 'd-1', items: [], nextCursor: null });
    await all;
  });

  it('RGWUX01 encodes IDs so they cannot add a path segment or a query', async () => {
    const result = firstValueFrom(api.getProposal('d/../x', 'p?y=1'));
    backend.expectOne(`${DRAFTS}/d%2F..%2Fx/ai-proposals/p%3Fy%3D1`).flush({});
    await result;
  });

  it('RGWUX03 accepts with no body and rejects with only the reason code', async () => {
    const accepted = firstValueFrom(api.acceptProposal('d-1', 'p-1'));
    const accept = backend.expectOne(`${DRAFTS}/d-1/ai-proposals/p-1/accept`);
    expect(accept.request.method).toBe('POST');
    expect(accept.request.body).toBeNull();
    accept.flush({ proposalId: 'p-1', status: 'ACCEPTED' });
    await expect(accepted).resolves.toEqual({ proposalId: 'p-1', status: 'ACCEPTED' });

    const rejected = firstValueFrom(api.rejectProposal('d-1', 'p-1', 'NOT_ENTAILED'));
    const reject = backend.expectOne(`${DRAFTS}/d-1/ai-proposals/p-1/reject`);
    expect(reject.request.method).toBe('POST');
    expect(reject.request.body).toEqual({ reason: 'NOT_ENTAILED' });
    reject.flush({ proposalId: 'p-1', status: 'REJECTED' });
    await rejected;
  });

  it('RGWUX04 sends validate, approve and publish with no body and draft reject with only the reason', async () => {
    const answer = { draftId: 'd/1', state: 'VALIDATED', version: 3, outcome: 'SUCCEEDED', findings: [] };
    const calls = [
      { send: () => api.validateDraft('d/1'), path: 'validate', body: null },
      { send: () => api.approveDraft('d/1'), path: 'approve', body: null },
      { send: () => api.publishDraft('d/1'), path: 'publish', body: null },
      { send: () => api.rejectDraft('d/1', 'SOURCE_DEFECT'), path: 'reject', body: { reason: 'SOURCE_DEFECT' } },
    ];
    for (const call of calls) {
      const result = firstValueFrom(call.send());
      const request = backend.expectOne(`${DRAFTS}/d%2F1/${call.path}`);
      expect(request.request.method).toBe('POST');
      expect(request.request.body).toEqual(call.body);
      request.flush(answer);
      await expect(result).resolves.toEqual(answer);
    }
  });
});
```

Create `web/src/app/shared/ui/labels.spec.ts`:

```typescript
import {
  actionLabel,
  draftStateLabel,
  proposalStatusLabel,
  rejectReasonLabel,
  validationFindingLabel,
} from './labels';

describe('labels', () => {
  it('RGWUX04 names known codes in words', () => {
    expect(draftStateLabel('HUMAN_APPROVED')).toBe('Approved');
    expect(proposalStatusLabel('AI_PROPOSED')).toBe('Awaiting review');
    expect(validationFindingLabel('PROPOSAL_UNDECIDED')).toBe('Some AI proposals are not decided yet');
    expect(actionLabel('PUBLISH')).toBe('Publish draft');
  });

  it('RGWUX04 shows a code this release does not know as the code itself', () => {
    expect(draftStateLabel('ARCHIVED')).toBe('ARCHIVED');
    expect(proposalStatusLabel('ESCALATED')).toBe('ESCALATED');
    expect(validationFindingLabel('NEW_CHECK')).toBe('NEW_CHECK');
    expect(actionLabel('toString')).toBe('toString');
    expect(rejectReasonLabel('NEW_REASON')).toBe('NEW_REASON');
  });

  it('RGWUX04 names both proposal and draft reject reasons', () => {
    expect(rejectReasonLabel('NOT_ENTAILED')).toBe('The source does not support this rule');
    expect(rejectReasonLabel('SOURCE_DEFECT')).toBe('The source document is defective');
    expect(rejectReasonLabel('SUPERSEDED_BY_NEWER_DRAFT')).toBe('A newer draft replaces this one');
  });
});
```

Replace `web/src/app/features/proposals/review-store.spec.ts` with:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { APP_CONFIG } from '../../core/config/app-config';
import type { DraftDetail, DraftSummary, ProposalDetail } from '../../core/api/generated';
import { ReviewStore } from './review-store';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function draft(state: DraftSummary['state'] = 'DRAFT_AI_PROPOSED'): DraftDetail {
  return {
    draft: {
      draftId: 'd-1',
      state,
      version: 1,
      createdAt: '2026-12-01T00:00:00Z',
      sourceId: 'ecfr-title45-hipaa',
      requestKey: 'r',
      parserId: 'ecfr-full-xml',
      unitCount: 3,
      sourcePublished: null,
      editionNote: null,
      proposalCounts: { aiProposed: 1, verifierFailed: 0, accepted: 0, rejected: 0 },
    },
    latestValidation: null,
    history: [],
  };
}

function proposal(id: string, status: ProposalDetail['status'] = 'AI_PROPOSED'): ProposalDetail {
  return {
    proposalId: id,
    draftId: 'd-1',
    unitLocator: 'ecfr:45/164/C/164.308(a)(1)(i)',
    status,
    proposal: {},
    findings: [],
    citedUnits: [],
    history: [],
    modelId: null,
    promptVersion: null,
    stagedAt: '2026-12-01T00:00:00Z',
  };
}

/** Lets awaited HTTP responses run on to the store's next request. */
const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('ReviewStore', () => {
  let store: ReviewStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        ReviewStore,
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    store = TestBed.inject(ReviewStore);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function read(next: ProposalDetail, detail: DraftDetail = draft()): Promise<void> {
    backend.expectOne(DRAFT).flush(detail);
    backend.expectOne(`${DRAFT}/ai-proposals/${next.proposalId}`).flush(next);
    await settle();
  }

  function list(status: string) {
    return backend.expectOne((r) => r.url === `${DRAFT}/ai-proposals` && r.params.get('status') === status);
  }

  async function opened(): Promise<void> {
    const done = store.open('d-1', 'p-1');
    await read(proposal('p-1'));
    await done;
  }

  it('RGWUX03 shows nothing as decided until the server answers, then reads the item again', async () => {
    await opened();
    const done = store.decide({ kind: 'accept' });
    const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/accept`);
    expect(command.request.method).toBe('POST');
    expect(store.busy()).toBe(true);
    expect(store.result()).toBeNull();
    expect(store.proposal()?.status).toBe('AI_PROPOSED');

    command.flush({ proposalId: 'p-1', status: 'ACCEPTED' });
    await settle();
    expect(store.result()).toBeNull();
    await read(proposal('p-1', 'ACCEPTED'));
    list('AI_PROPOSED').flush({ draftId: 'd-1', items: [{ proposalId: 'p-2' }], nextCursor: null });
    await done;

    expect(store.proposal()?.status).toBe('ACCEPTED');
    expect(store.result()).toEqual({ ok: true, message: 'Proposal accepted.', next: 'p-2' });
    expect(store.busy()).toBe(false);
  });

  it('RGWUX03 names the state the server holds after a conflict', async () => {
    await opened();
    const done = store.decide({ kind: 'reject', reason: 'LOGIC_ERROR' });
    const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/reject`);
    expect(command.request.body).toEqual({ reason: 'LOGIC_ERROR' });
    command.flush({ status: 409, code: 'CONCURRENT_UPDATE' }, { status: 409, statusText: 'Conflict' });
    await settle();
    await read(proposal('p-1', 'ACCEPTED'), draft('VALIDATED'));
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'This item changed since you opened it. It is now Accepted (draft: Validated).',
    });
    expect(store.busy()).toBe(false);
  });

  it('RGWUX04 names a state this release does not know by its code after a conflict', async () => {
    await opened();
    const done = store.decide({ kind: 'accept' });
    backend
      .expectOne(`${DRAFT}/ai-proposals/p-1/accept`)
      .flush({ status: 409, code: 'ILLEGAL_TRANSITION' }, { status: 409, statusText: 'Conflict' });
    await settle();
    const unknown = { ...proposal('p-1'), status: 'ESCALATED' } as unknown as ProposalDetail;
    await read(unknown, draft('ARCHIVED' as DraftSummary['state']));
    await done;

    expect(store.result()?.message).toBe('This item changed since you opened it. It is now ESCALATED (draft: ARCHIVED).');
  });

  it('RGWUX03 falls back to verifier failures, then says when every proposal is decided', async () => {
    await opened();
    const done = store.decide({ kind: 'reject', reason: 'NOT_ENTAILED' });
    backend.expectOne(`${DRAFT}/ai-proposals/p-1/reject`).flush({ proposalId: 'p-1', status: 'REJECTED' });
    await settle();
    await read(proposal('p-1', 'REJECTED'));
    list('AI_PROPOSED').flush({ draftId: 'd-1', items: [], nextCursor: null });
    await settle();
    list('VERIFIER_FAILED').flush({ draftId: 'd-1', items: [], nextCursor: null });
    await done;

    expect(store.result()).toEqual({ ok: true, message: 'Proposal rejected.', next: null });
  });

  it('RGWUX02 drops a late answer for a proposal that is no longer open', async () => {
    const first = store.open('d-1', 'p-1');
    const second = store.open('d-1', 'p-2');
    const drafts = backend.match(DRAFT);
    expect(drafts).toHaveLength(2);
    drafts[1].flush(draft());
    backend.expectOne(`${DRAFT}/ai-proposals/p-2`).flush(proposal('p-2'));
    drafts[0].flush(draft());
    backend.expectOne(`${DRAFT}/ai-proposals/p-1`).flush(proposal('p-1'));
    await Promise.all([first, second]);

    expect(store.proposal()?.proposalId).toBe('p-2');
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test` (sandbox off)
Expected: FAIL. The test build reports the missing members: `validateDraft`, `approveDraft`, `publishDraft` and `rejectDraft` on `ComplyApi`, and `DRAFT_REJECT_REASONS`, `draftStateLabel`, `proposalStatusLabel` and `validationFindingLabel` from `labels`.

- [ ] **Step 3: Implement**

Replace `web/src/app/core/api/comply-api.ts` with:

```typescript
// implements: RGW-WEB-02, RGW-UX-01, RGW-UX-03, RGW-UX-04
import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import type { Observable } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import type {
  AcceptAiProposalData,
  ApproveDraftData,
  DraftDetail,
  GetAiProposalData,
  GetDraftData,
  ListAiProposalsData,
  ListDraftsData,
  ListDraftsResponse,
  ProposalDecisionResponse,
  ProposalDetail,
  ProposalSummaryPage,
  PublishDraftData,
  RejectAiProposalData,
  RejectDraftData,
  RejectRequest,
  ReviewResponse,
  ValidateDraftData,
} from './generated';
import type { Me } from './me';

export type ProposalStatus = ProposalSummaryPage['items'][number]['status'];
export type RejectReason = RejectRequest['reason'];
export type DraftState = ReviewResponse['state'];
export type ValidationFinding = ReviewResponse['findings'][number];

/** The summary view's filters; view=summary is always sent, so the server never returns whole documents here. */
export type ProposalQuery = Omit<NonNullable<ListAiProposalsData['query']>, 'view'>;

/**
 * Typed calls to comply-api. Paths and shapes come from the generated types (src/app/core/api/generated), so a
 * changed path or field in admin-catalog.yaml fails compilation here. Only this class builds API URLs.
 */
@Injectable({ providedIn: 'root' })
export class ComplyApi {
  private readonly http = inject(HttpClient);
  private readonly origin = inject(APP_CONFIG).apiOrigin;

  me(): Observable<Me> {
    return this.http.get<Me>(`${this.origin}/v1/me`);
  }

  listDrafts(query: NonNullable<ListDraftsData['query']> = {}): Observable<ListDraftsResponse> {
    const path: ListDraftsData['url'] = '/v1/admin/catalog-drafts';
    return this.http.get<ListDraftsResponse>(this.origin + path, { params: toParams(query) });
  }

  getDraft(draftId: string): Observable<DraftDetail> {
    const path: GetDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}';
    return this.http.get<DraftDetail>(this.origin + expand(path, { draftId }));
  }

  listProposals(draftId: string, query: ProposalQuery = {}): Observable<ProposalSummaryPage> {
    const path: ListAiProposalsData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals';
    return this.http.get<ProposalSummaryPage>(this.origin + expand(path, { draftId }), {
      params: toParams({ view: 'summary', ...query }),
    });
  }

  getProposal(draftId: string, proposalId: string): Observable<ProposalDetail> {
    const path: GetAiProposalData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}';
    return this.http.get<ProposalDetail>(this.origin + expand(path, { draftId, proposalId }));
  }

  acceptProposal(draftId: string, proposalId: string): Observable<ProposalDecisionResponse> {
    const path: AcceptAiProposalData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}/accept';
    return this.http.post<ProposalDecisionResponse>(this.origin + expand(path, { draftId, proposalId }), null);
  }

  rejectProposal(draftId: string, proposalId: string, reason: RejectReason): Observable<ProposalDecisionResponse> {
    const path: RejectAiProposalData['url'] = '/v1/admin/catalog-drafts/{draftId}/ai-proposals/{proposalId}/reject';
    const body: RejectAiProposalData['body'] = { reason };
    return this.http.post<ProposalDecisionResponse>(this.origin + expand(path, { draftId, proposalId }), body);
  }

  /** Answers 200 with outcome FAILED and the findings when the draft does not pass; the state is then unchanged. */
  validateDraft(draftId: string): Observable<ReviewResponse> {
    const path: ValidateDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/validate';
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), null);
  }

  approveDraft(draftId: string): Observable<ReviewResponse> {
    const path: ApproveDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/approve';
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), null);
  }

  rejectDraft(draftId: string, reason: RejectReason): Observable<ReviewResponse> {
    const path: RejectDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/reject';
    const body: RejectDraftData['body'] = { reason };
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), body);
  }

  publishDraft(draftId: string): Observable<ReviewResponse> {
    const path: PublishDraftData['url'] = '/v1/admin/catalog-drafts/{draftId}/publish';
    return this.http.post<ReviewResponse>(this.origin + expand(path, { draftId }), null);
  }
}

function toParams(query: Record<string, string | number | undefined>): HttpParams {
  let params = new HttpParams();
  for (const [key, value] of Object.entries(query)) {
    if (value !== undefined) {
      params = params.set(key, String(value));
    }
  }
  return params;
}

/** Fills {name} segments; each value is percent-encoded, so an ID can never add a path segment or a query. */
function expand(template: string, values: Record<string, string>): string {
  return template.replace(/\{(\w+)\}/g, (_match, name: string) => {
    const value = values[name];
    if (value === undefined) {
      throw new Error(`missing path value ${name}`);
    }
    return encodeURIComponent(value);
  });
}
```

Replace `web/src/app/shared/ui/labels.ts` with:

```typescript
// implements: RGW-UX-01, RGW-UX-02, RGW-UX-03, RGW-UX-04
import type { ProposalStatus, RejectReason, ValidationFinding } from '../../core/api/comply-api';
import type { DraftSummary, ProposalFinding } from '../../core/api/generated';

export type DraftState = DraftSummary['state'];
export type FindingCode = ProposalFinding['code'];

/** Words for server states. The server decides every state; these only name them. */
export const PROPOSAL_STATUS_LABELS: Record<ProposalStatus, string> = {
  AI_PROPOSED: 'Awaiting review',
  VERIFIER_FAILED: 'Verifier failed',
  ACCEPTED: 'Accepted',
  REJECTED: 'Rejected',
};

export const DRAFT_STATE_LABELS: Record<DraftState, string> = {
  DRAFT_PARSED: 'Parsed',
  DRAFT_AI_PROPOSED: 'AI proposed',
  VALIDATED: 'Validated',
  HUMAN_APPROVED: 'Approved',
  PUBLISHED: 'Published',
  SUPERSEDED: 'Superseded',
  WITHDRAWN: 'Withdrawn',
  REJECTED: 'Rejected',
};

export const FINDING_LABELS: Record<FindingCode, string> = {
  NOT_ENTAILED: 'The source does not support the rule',
  MISSING_CONDITION: 'A condition in the source is missing',
  LOGIC_ERROR: 'The logic is wrong',
  OVERGENERALIZED: 'The rule is broader than the source',
  CONFLICT: 'The rule conflicts with another unit',
  CITATION_WRONG: 'A citation does not say this',
  SOURCE_STALE: 'The source has changed',
};

/** The reasons the workbench offers, in the spec's order (section 6). The server accepts more; these are the review ones. */
export const REJECT_REASONS: readonly { readonly code: RejectReason; readonly label: string }[] = [
  { code: 'NOT_ENTAILED', label: 'The source does not support this rule' },
  { code: 'CITATION_WRONG', label: 'A citation is wrong' },
  { code: 'LOGIC_ERROR', label: 'The logic is wrong' },
  { code: 'OUT_OF_SCOPE', label: 'Out of scope' },
  { code: 'OTHER', label: 'Other' },
];

/** The reasons the draft page offers for rejecting a whole draft (the server's catalog reasons). */
export const DRAFT_REJECT_REASONS: readonly { readonly code: RejectReason; readonly label: string }[] = [
  { code: 'SOURCE_DEFECT', label: 'The source document is defective' },
  { code: 'PARSER_DEFECT', label: 'The source was parsed wrongly' },
  { code: 'SUPERSEDED_BY_NEWER_DRAFT', label: 'A newer draft replaces this one' },
  { code: 'OUT_OF_SCOPE', label: 'Out of scope' },
  { code: 'OTHER', label: 'Other' },
];

/** Why a draft did not pass validation. The server returns the codes; these only explain them. */
export const VALIDATION_FINDING_LABELS: Record<ValidationFinding, string> = {
  RUN_NOT_SUCCEEDED: 'The normalization run did not succeed',
  UNIT_SCHEMA_INVALID: 'A unit does not match the canonical schema',
  LOCATOR_MISSING: 'A cited or parent unit is missing',
  DUPLICATE_CITATION: 'Two units have the same locator',
  CURRENT_CONFLICT: 'This run is already in the current catalog',
  STALE_DRAFT: 'A newer run of this source is already published',
  PROPOSAL_UNDECIDED: 'Some AI proposals are not decided yet',
  PREDICATE_INVALID: 'An accepted rule has an invalid predicate',
  FACT_UNDEFINED: 'An accepted rule uses a fact the catalog does not define',
};

const ACTION_LABELS: Record<string, string> = {
  VALIDATE: 'Validate draft',
  APPROVE: 'Approve draft',
  REJECT: 'Reject draft',
  PUBLISH: 'Publish draft',
  ACCEPT_PROPOSAL: 'Accept proposal',
  REJECT_PROPOSAL: 'Reject proposal',
};

/** A code this release does not know is shown as itself, never as "undefined". */
function lookup(labels: Readonly<Record<string, string>>, code: string): string {
  return Object.hasOwn(labels, code) ? labels[code] : code;
}

export function actionLabel(action: string): string {
  return lookup(ACTION_LABELS, action);
}

export function draftStateLabel(state: string): string {
  return lookup(DRAFT_STATE_LABELS, state);
}

export function proposalStatusLabel(status: string): string {
  return lookup(PROPOSAL_STATUS_LABELS, status);
}

export function validationFindingLabel(code: string): string {
  return lookup(VALIDATION_FINDING_LABELS, code);
}

/** Proposal and draft reasons share codes (OUT_OF_SCOPE, OTHER) with the same meaning, so either list names them. */
export function rejectReasonLabel(code: string): string {
  return [...REJECT_REASONS, ...DRAFT_REJECT_REASONS].find((reason) => reason.code === code)?.label ?? code;
}
```

Replace `web/src/app/features/proposals/review-store.ts` with:

```typescript
// implements: RGW-UX-02, RGW-UX-03, RGW-UX-04
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { type Observable, firstValueFrom, forkJoin } from 'rxjs';
import { ComplyApi, type RejectReason } from '../../core/api/comply-api';
import type { DraftDetail, ProposalDetail } from '../../core/api/generated';
import { type UiError, changedMessage, toUiError } from '../../core/errors/ui-error';
import { draftStateLabel, proposalStatusLabel } from '../../shared/ui/labels';

export type ReviewCommand = { readonly kind: 'accept' } | { readonly kind: 'reject'; readonly reason: RejectReason };

/** What the last command did, shown once the item has been read again. */
export interface ReviewResult {
  readonly ok: boolean;
  readonly message: string;
  /** After a decision: the next undecided proposal, or null when none is left. Undefined after a failure. */
  readonly next?: string | null;
}

/**
 * The workbench's state for one proposal, provided by the workbench page. Every command is followed by a fresh read,
 * so the page only ever shows what the server holds; nothing is updated optimistically (spec section 6).
 */
@Injectable()
export class ReviewStore {
  private readonly api = inject(ComplyApi);
  private generation = 0;

  constructor() {
    // Leaving the page ends the store: a command still in flight stops at its generation checks and reads nothing more.
    inject(DestroyRef).onDestroy(() => this.generation++);
  }

  readonly draft = signal<DraftDetail | null>(null);
  readonly proposal = signal<ProposalDetail | null>(null);
  readonly loadError = signal<UiError | null>(null);
  readonly busy = signal(false);
  readonly result = signal<ReviewResult | null>(null);

  /** Reads a proposal and its draft. Anything still arriving for the previous proposal is dropped. */
  async open(draftId: string, proposalId: string): Promise<void> {
    const generation = ++this.generation;
    this.draft.set(null);
    this.proposal.set(null);
    this.loadError.set(null);
    this.result.set(null);
    this.busy.set(false);
    await this.read(generation, draftId, proposalId);
  }

  /** Sends one command, reads the item again, and then, if it was decided, looks up the next undecided proposal. */
  async decide(command: ReviewCommand): Promise<void> {
    const current = this.proposal();
    if (current === null || this.busy()) {
      return;
    }
    const generation = this.generation;
    const { draftId, proposalId } = current;
    this.busy.set(true);
    this.result.set(null);
    let failure: UiError | null = null;
    try {
      await firstValueFrom(this.send(draftId, proposalId, command));
    } catch (error) {
      failure = toUiError(error);
    }
    if (generation !== this.generation) {
      return;
    }
    const fresh = await this.read(generation, draftId, proposalId);
    if (generation !== this.generation) {
      return;
    }
    if (failure === null) {
      const next = await this.nextUndecided(draftId);
      if (generation !== this.generation) {
        return;
      }
      this.result.set({ ok: true, message: command.kind === 'accept' ? 'Proposal accepted.' : 'Proposal rejected.', next });
    } else {
      this.result.set({ ok: false, message: fresh && failure.kind === 'changed' ? this.changed() : failure.message });
    }
    this.busy.set(false);
  }

  private send(draftId: string, proposalId: string, command: ReviewCommand): Observable<unknown> {
    return command.kind === 'accept'
      ? this.api.acceptProposal(draftId, proposalId)
      : this.api.rejectProposal(draftId, proposalId, command.reason);
  }

  /** True when the item was read; on failure the last good copy stays on screen under the error. */
  private async read(generation: number, draftId: string, proposalId: string): Promise<boolean> {
    try {
      const { draft, proposal } = await firstValueFrom(
        forkJoin({ draft: this.api.getDraft(draftId), proposal: this.api.getProposal(draftId, proposalId) }),
      );
      if (generation === this.generation) {
        this.draft.set(draft);
        this.proposal.set(proposal);
        this.loadError.set(null);
      }
      return true;
    } catch (error) {
      if (generation === this.generation) {
        this.loadError.set(toUiError(error));
      }
      return false;
    }
  }

  /** Awaiting review first, then verifier failures; null when every proposal is decided or the lookup fails. */
  private async nextUndecided(draftId: string): Promise<string | null> {
    try {
      for (const status of ['AI_PROPOSED', 'VERIFIER_FAILED'] as const) {
        const page = await firstValueFrom(this.api.listProposals(draftId, { status, limit: 1 }));
        if (page.items.length > 0) {
          return page.items[0].proposalId;
        }
      }
    } catch {
      // The decision stands; the reviewer can go back to the queue.
    }
    return null;
  }

  /** The conflict message naming the state just read (spec section 6). */
  private changed(): string {
    const proposal = this.proposal();
    const draft = this.draft();
    if (proposal === null || draft === null) {
      return changedMessage('unknown');
    }
    return changedMessage(`${proposalStatusLabel(proposal.status)} (draft: ${draftStateLabel(draft.draft.state)})`);
  }
}
```

Replace `web/src/app/features/drafts/drafts-page.ts` with:

```typescript
// implements: RGW-UX-01
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import type { DraftSummary } from '../../core/api/generated';
import { PagedList } from '../../shared/data/paged-list';
import { draftStateLabel } from '../../shared/ui/labels';

/** Every draft, newest first as the server orders them, with what is left to review. */
@Component({
  selector: 'app-drafts-page',
  imports: [DatePipe, MatButtonModule, RouterLink],
  templateUrl: './drafts-page.html',
  styleUrl: './drafts.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftsPage {
  private readonly api = inject(ComplyApi);
  protected readonly drafts = new PagedList<DraftSummary>((cursor) => this.api.listDrafts({ cursor, limit: 25 }));
  protected readonly stateLabel = draftStateLabel;

  constructor() {
    this.drafts.start();
  }
}
```

Replace `web/src/app/features/drafts/drafts-page.html` with:

```html
<h1>Drafts</h1>
@if (drafts.error(); as error) {
  <p class="error" role="alert">{{ error.message }}</p>
}
@if (drafts.loaded() && drafts.items().length === 0) {
  <p>No drafts yet. A draft appears here after a source is ingested.</p>
}
@if (drafts.items().length > 0) {
  <table>
    <caption class="visually-hidden">Drafts</caption>
    <thead>
      <tr>
        <th scope="col">Source</th>
        <th scope="col">Edition</th>
        <th scope="col">State</th>
        <th scope="col">Awaiting review</th>
        <th scope="col">Verifier failed</th>
        <th scope="col">Created (UTC)</th>
      </tr>
    </thead>
    <tbody>
      @for (draft of drafts.items(); track draft.draftId) {
        <tr>
          <th scope="row"><a [routerLink]="['/drafts', draft.draftId]">{{ draft.sourceId }}</a></th>
          <td>{{ draft.editionNote ?? draft.sourcePublished ?? 'Not stated' }}</td>
          <td>{{ stateLabel(draft.state) }}</td>
          <td>{{ draft.proposalCounts.aiProposed }}</td>
          <td>{{ draft.proposalCounts.verifierFailed }}</td>
          <td>{{ draft.createdAt | date: 'yyyy-MM-dd HH:mm' : 'UTC' }}</td>
        </tr>
      }
    </tbody>
  </table>
}
@if (drafts.nextCursor() !== null) {
  <button mat-stroked-button type="button" (click)="drafts.more()" [disabled]="drafts.loading()">Load more drafts</button>
}
@if (drafts.loading()) {
  <p role="status">Loading…</p>
}
```

- [ ] **Step 4: Run the tests and lint**

Run: `npm --prefix web test`, then `npm --prefix web run lint`.
Expected: 51 tests in 13 files pass; lint is clean. The new review-store test `RGWUX04 names a state this release does not know by its code after a conflict` passes with "It is now ESCALATED (draft: ARCHIVED)."

- [ ] **Step 5: Commit**

```bash
git add web/src/app/core/api/comply-api.ts
git add web/src/app/core/api/comply-api.spec.ts
git add web/src/app/shared/ui/labels.ts
git add web/src/app/shared/ui/labels.spec.ts
git add web/src/app/features/proposals/review-store.ts
git add web/src/app/features/proposals/review-store.spec.ts
git add web/src/app/features/drafts/drafts-page.ts
git add web/src/app/features/drafts/drafts-page.html
git commit -m "Add the draft commands to ComplyApi and show unknown codes as themselves"
```

---

### Task 2: What a draft offers, and the publication store

**Files:**
- Create: `web/src/app/features/drafts/draft-actions.ts`
- Create: `web/src/app/features/drafts/draft-actions.spec.ts`
- Create: `web/src/app/features/drafts/publication-store.ts`
- Create: `web/src/app/features/drafts/publication-store.spec.ts`

**Interfaces:**
- Consumes:
  - Task 1 `ComplyApi` draft commands, `DraftState`, `RejectReason`, `draftStateLabel`;
  - RGW-3 `changedMessage`, `toUiError`, `UiError`; RGW-2 `Me`; the generated `Decision`, `DraftDetail`, `ReviewResponse`.
- Produces:
  - `interface DraftActions {validate, approve, reject, publish: boolean; notes: readonly string[]}`;
  - `draftActions(state: string, me: Me | null, history: readonly Decision[]): DraftActions`;
  - `type DraftCommand = {kind: 'validate'} | {kind: 'approve'} | {kind: 'publish'} | {kind: 'reject'; reason: RejectReason}`;
  - `interface PublicationResult {ok: boolean; message: string; findings: readonly string[]}`;
  - `PublicationStore` (provided by the draft page): signals `draft`, `loadError`, `busy`, `result`; `open(draftId): Promise<void>`; `run(command: DraftCommand): Promise<void>`.

- [ ] **Step 1: Write the failing tests**

Create `web/src/app/features/drafts/draft-actions.spec.ts`:

```typescript
import type { Decision } from '../../core/api/generated';
import type { Me } from '../../core/api/me';
import { draftActions } from './draft-actions';

function me(subjectRef: string, ...roles: string[]): Me {
  return { tenantId: 't', subjectRef, roles, tenantStatus: 'ACTIVE' };
}

function approval(subjectRef: string, outcome: Decision['outcome'] = 'SUCCEEDED'): Decision {
  return {
    action: 'APPROVE',
    outcome,
    role: 'CATALOG_REVIEWER',
    subjectRef,
    reason: null,
    findings: [],
    decidedAt: '2026-12-01T00:00:00Z',
  };
}

const REVIEWER = me('reviewer-1', 'CATALOG_REVIEWER');
const PUBLISHER = me('publisher-1', 'CATALOG_PUBLISHER');
const BOTH = me('reviewer-1', 'CATALOG_REVIEWER', 'CATALOG_PUBLISHER');

describe('draftActions', () => {
  it('RGWUX04 offers a reviewer validate, approve and reject only in the states that allow them', () => {
    expect(draftActions('DRAFT_PARSED', REVIEWER, [])).toEqual({
      validate: true,
      approve: false,
      reject: true,
      publish: false,
      notes: [],
    });
    expect(draftActions('DRAFT_AI_PROPOSED', REVIEWER, [])).toMatchObject({ validate: true, approve: false, reject: true });
    expect(draftActions('VALIDATED', REVIEWER, [])).toMatchObject({ validate: false, approve: true, reject: true });
    expect(draftActions('HUMAN_APPROVED', REVIEWER, [approval('reviewer-1')])).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['Publishing needs the catalog publisher role.'],
    });
  });

  it('RGWUX04 offers a publisher only publish, and only once the draft is approved', () => {
    expect(draftActions('VALIDATED', PUBLISHER, [])).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: false,
      notes: ['Validating, approving and rejecting a draft need the catalog reviewer role.'],
    });
    expect(draftActions('HUMAN_APPROVED', PUBLISHER, [approval('reviewer-1')])).toEqual({
      validate: false,
      approve: false,
      reject: false,
      publish: true,
      notes: [],
    });
  });

  it('RGWUX04 does not offer publish to the operator who approved the draft, and says why', () => {
    const history = [approval('publisher-1', 'FAILED'), approval('reviewer-1')];
    expect(draftActions('HUMAN_APPROVED', BOTH, history)).toEqual({
      validate: false,
      approve: false,
      reject: true,
      publish: false,
      notes: ['You approved this draft. A different operator must publish it.'],
    });
    expect(draftActions('HUMAN_APPROVED', me('publisher-1', 'CATALOG_PUBLISHER'), history).publish).toBe(true);
  });

  it('RGWUX04 offers nothing on a closed draft or without a session', () => {
    for (const state of ['PUBLISHED', 'SUPERSEDED', 'WITHDRAWN', 'REJECTED', 'ARCHIVED']) {
      expect(draftActions(state, BOTH, [])).toEqual({
        validate: false,
        approve: false,
        reject: false,
        publish: false,
        notes: ['This draft is closed; no command applies to it.'],
      });
    }
    expect(draftActions('VALIDATED', null, [])).toMatchObject({ validate: false, approve: false, reject: false });
  });
});
```

Create `web/src/app/features/drafts/publication-store.spec.ts`:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { APP_CONFIG } from '../../core/config/app-config';
import type { DraftDetail, DraftSummary, ReviewResponse } from '../../core/api/generated';
import { PublicationStore } from './publication-store';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function draft(state: DraftSummary['state']): DraftDetail {
  return {
    draft: {
      draftId: 'd-1',
      state,
      version: 1,
      createdAt: '2026-12-01T00:00:00Z',
      sourceId: 'ecfr-title45-hipaa',
      requestKey: 'r',
      parserId: 'ecfr-full-xml',
      unitCount: 3,
      sourcePublished: null,
      editionNote: null,
      proposalCounts: { aiProposed: 0, verifierFailed: 0, accepted: 1, rejected: 0 },
    },
    latestValidation: null,
    history: [],
  };
}

function answer(state: ReviewResponse['state'], outcome: ReviewResponse['outcome'] = 'SUCCEEDED'): ReviewResponse {
  return { draftId: 'd-1', state, version: 2, outcome, findings: outcome === 'FAILED' ? ['PROPOSAL_UNDECIDED'] : [] };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('PublicationStore', () => {
  let store: PublicationStore;
  let backend: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        PublicationStore,
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    store = TestBed.inject(PublicationStore);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function opened(state: DraftSummary['state']): Promise<void> {
    const done = store.open('d-1');
    backend.expectOne(DRAFT).flush(draft(state));
    await done;
  }

  async function reread(state: DraftSummary['state']): Promise<void> {
    await settle();
    backend.expectOne(DRAFT).flush(draft(state));
  }

  it('RGWUX04 shows nothing as done until the server answers, then reads the draft again', async () => {
    await opened('DRAFT_AI_PROPOSED');
    const done = store.run({ kind: 'validate' });
    const command = backend.expectOne(`${DRAFT}/validate`);
    expect(command.request.body).toBeNull();
    expect(store.busy()).toBe(true);
    expect(store.result()).toBeNull();

    command.flush(answer('VALIDATED'));
    await settle();
    expect(store.result()).toBeNull();
    expect(store.draft()?.draft.state).toBe('DRAFT_AI_PROPOSED');
    await reread('VALIDATED');
    await done;

    expect(store.draft()?.draft.state).toBe('VALIDATED');
    expect(store.result()).toEqual({ ok: true, message: 'Draft validated.', findings: [] });
    expect(store.busy()).toBe(false);
  });

  it('RGWUX04 shows the findings when the draft does not pass validation', async () => {
    await opened('DRAFT_AI_PROPOSED');
    const done = store.run({ kind: 'validate' });
    backend.expectOne(`${DRAFT}/validate`).flush(answer('DRAFT_AI_PROPOSED', 'FAILED'));
    await reread('DRAFT_AI_PROPOSED');
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'The draft did not pass validation and stays as it was.',
      findings: ['PROPOSAL_UNDECIDED'],
    });
  });

  it('RGWUX04 names the state the server holds after a conflict', async () => {
    await opened('HUMAN_APPROVED');
    const done = store.run({ kind: 'publish' });
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 409, code: 'PUBLICATION_CONFLICT' }, { status: 409, statusText: 'Conflict' });
    await reread('PUBLISHED');
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'This item changed since you opened it. It is now Published.',
      findings: [],
    });
  });

  it('RGWUX04 explains separation of duties when the approver tries to publish', async () => {
    await opened('HUMAN_APPROVED');
    const done = store.run({ kind: 'publish' });
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 403, code: 'SEPARATION_OF_DUTIES' }, { status: 403, statusText: 'Forbidden' });
    await reread('HUMAN_APPROVED');
    await done;

    expect(store.result()).toEqual({
      ok: false,
      message: 'A different operator must publish this draft.',
      findings: [],
    });
  });

  it('RGWUX04 rejects with only the reason and approves with no body', async () => {
    await opened('VALIDATED');
    const approved = store.run({ kind: 'approve' });
    const approve = backend.expectOne(`${DRAFT}/approve`);
    expect(approve.request.body).toBeNull();
    approve.flush(answer('HUMAN_APPROVED'));
    await reread('HUMAN_APPROVED');
    await approved;
    expect(store.result()?.message).toBe('Draft approved.');

    const rejected = store.run({ kind: 'reject', reason: 'PARSER_DEFECT' });
    const reject = backend.expectOne(`${DRAFT}/reject`);
    expect(reject.request.body).toEqual({ reason: 'PARSER_DEFECT' });
    reject.flush(answer('REJECTED'));
    await reread('REJECTED');
    await rejected;
    expect(store.result()).toEqual({ ok: true, message: 'Draft rejected.', findings: [] });
  });

  it('RGWUX04 sends one command at a time', async () => {
    await opened('VALIDATED');
    const first = store.run({ kind: 'approve' });
    await store.run({ kind: 'reject', reason: 'OTHER' });
    backend.expectOne(`${DRAFT}/approve`).flush(answer('HUMAN_APPROVED'));
    await reread('HUMAN_APPROVED');
    await first;
    backend.expectNone(`${DRAFT}/reject`);
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. The two new spec files cannot resolve `./draft-actions` and `./publication-store`.

- [ ] **Step 3: Implement**

Create `web/src/app/features/drafts/draft-actions.ts`:

```typescript
// implements: RGW-UX-04
import type { Decision } from '../../core/api/generated';
import type { DraftState } from '../../core/api/comply-api';
import type { Me } from '../../core/api/me';

/** The draft commands this operator may send now, and why any other is not offered. */
export interface DraftActions {
  readonly validate: boolean;
  readonly approve: boolean;
  readonly reject: boolean;
  readonly publish: boolean;
  /** Plain sentences shown beside the commands; empty when nothing needs explaining. */
  readonly notes: readonly string[];
}

const REVIEWER_STATES: readonly DraftState[] = ['DRAFT_PARSED', 'DRAFT_AI_PROPOSED', 'VALIDATED', 'HUMAN_APPROVED'];

/**
 * Mirrors the server's rules only to decide what to offer; the server checks every command again (spec section 6).
 * Reviewer: validate a parsed or AI-proposed draft, approve a validated one, reject any draft not yet published.
 * Publisher: publish an approved draft, unless this operator approved it (separation of duties).
 */
export function draftActions(state: string, me: Me | null, history: readonly Decision[]): DraftActions {
  const roles = me?.roles ?? [];
  const reviewer = roles.includes('CATALOG_REVIEWER');
  const publisher = roles.includes('CATALOG_PUBLISHER');
  const open = (REVIEWER_STATES as readonly string[]).includes(state);
  const approver = lastApprover(history);
  const ownApproval = state === 'HUMAN_APPROVED' && me !== null && approver === me.subjectRef;
  const notes: string[] = [];
  if (!open && state !== 'HUMAN_APPROVED') {
    notes.push('This draft is closed; no command applies to it.');
  }
  if (open && state !== 'HUMAN_APPROVED' && !reviewer) {
    notes.push('Validating, approving and rejecting a draft need the catalog reviewer role.');
  }
  if (state === 'HUMAN_APPROVED' && !publisher) {
    notes.push('Publishing needs the catalog publisher role.');
  }
  if (ownApproval && publisher) {
    notes.push('You approved this draft. A different operator must publish it.');
  }
  return {
    validate: reviewer && (state === 'DRAFT_PARSED' || state === 'DRAFT_AI_PROPOSED'),
    approve: reviewer && state === 'VALIDATED',
    reject: reviewer && open,
    publish: publisher && state === 'HUMAN_APPROVED' && !ownApproval,
    notes,
  };
}

/** The server compares the publisher with the latest successful approval; history is oldest first. */
function lastApprover(history: readonly Decision[]): string | null {
  for (let i = history.length - 1; i >= 0; i--) {
    const decision = history[i];
    if (decision.action === 'APPROVE' && decision.outcome === 'SUCCEEDED') {
      return decision.subjectRef;
    }
  }
  return null;
}
```

Create `web/src/app/features/drafts/publication-store.ts`:

```typescript
// implements: RGW-UX-04
import { DestroyRef, Injectable, inject, signal } from '@angular/core';
import { type Observable, firstValueFrom } from 'rxjs';
import { ComplyApi, type RejectReason } from '../../core/api/comply-api';
import type { DraftDetail, ReviewResponse } from '../../core/api/generated';
import { type UiError, changedMessage, toUiError } from '../../core/errors/ui-error';
import { draftStateLabel } from '../../shared/ui/labels';

export type DraftCommand =
  | { readonly kind: 'validate' }
  | { readonly kind: 'approve' }
  | { readonly kind: 'publish' }
  | { readonly kind: 'reject'; readonly reason: RejectReason };

/** What the last command did, shown once the draft has been read again. */
export interface PublicationResult {
  readonly ok: boolean;
  readonly message: string;
  /** Validation finding codes when validation did not pass; empty otherwise. */
  readonly findings: readonly string[];
}

const DONE: Record<DraftCommand['kind'], string> = {
  validate: 'Draft validated.',
  approve: 'Draft approved.',
  publish: 'Draft published.',
  reject: 'Draft rejected.',
};

/**
 * The draft page's state, provided by the page. Like the review store, every command is followed by a fresh read and
 * nothing is shown as done before the server answers (spec section 6).
 */
@Injectable()
export class PublicationStore {
  private readonly api = inject(ComplyApi);
  private generation = 0;

  constructor() {
    inject(DestroyRef).onDestroy(() => this.generation++);
  }

  readonly draft = signal<DraftDetail | null>(null);
  readonly loadError = signal<UiError | null>(null);
  readonly busy = signal(false);
  readonly result = signal<PublicationResult | null>(null);

  async open(draftId: string): Promise<void> {
    const generation = ++this.generation;
    this.draft.set(null);
    this.loadError.set(null);
    this.result.set(null);
    this.busy.set(false);
    await this.read(generation, draftId);
  }

  async run(command: DraftCommand): Promise<void> {
    const current = this.draft();
    if (current === null || this.busy()) {
      return;
    }
    const generation = this.generation;
    const draftId = current.draft.draftId;
    this.busy.set(true);
    this.result.set(null);
    let answer: ReviewResponse | null = null;
    let failure: UiError | null = null;
    try {
      answer = await firstValueFrom(this.send(draftId, command));
    } catch (error) {
      failure = toUiError(error);
    }
    if (generation !== this.generation) {
      return;
    }
    const fresh = await this.read(generation, draftId);
    if (generation !== this.generation) {
      return;
    }
    this.result.set(this.outcome(command, answer, failure, fresh));
    this.busy.set(false);
  }

  private outcome(
    command: DraftCommand,
    answer: ReviewResponse | null,
    failure: UiError | null,
    fresh: boolean,
  ): PublicationResult {
    if (answer !== null && answer.outcome === 'FAILED') {
      return { ok: false, message: 'The draft did not pass validation and stays as it was.', findings: answer.findings };
    }
    if (answer !== null) {
      return { ok: true, message: DONE[command.kind], findings: [] };
    }
    const draft = this.draft();
    const message =
      fresh && failure?.kind === 'changed' && draft !== null
        ? changedMessage(draftStateLabel(draft.draft.state))
        : (failure?.message ?? '');
    return { ok: false, message, findings: [] };
  }

  private send(draftId: string, command: DraftCommand): Observable<ReviewResponse> {
    switch (command.kind) {
      case 'validate':
        return this.api.validateDraft(draftId);
      case 'approve':
        return this.api.approveDraft(draftId);
      case 'publish':
        return this.api.publishDraft(draftId);
      case 'reject':
        return this.api.rejectDraft(draftId, command.reason);
    }
  }

  private async read(generation: number, draftId: string): Promise<boolean> {
    try {
      const draft = await firstValueFrom(this.api.getDraft(draftId));
      if (generation === this.generation) {
        this.draft.set(draft);
        this.loadError.set(null);
      }
      return true;
    } catch (error) {
      if (generation === this.generation) {
        this.loadError.set(toUiError(error));
      }
      return false;
    }
  }
}
```

- [ ] **Step 4: Run the tests and lint**

Run: `npm --prefix web test`, then `npm --prefix web run lint`.
Expected: 61 tests in 15 files pass; lint is clean.

- [ ] **Step 5: Commit**

```bash
git add web/src/app/features/drafts/draft-actions.ts
git add web/src/app/features/drafts/draft-actions.spec.ts
git add web/src/app/features/drafts/publication-store.ts
git add web/src/app/features/drafts/publication-store.spec.ts
git commit -m "Decide which draft commands to offer and send them one at a time, reading the draft again after each"
```

---

### Task 3: The confirmation dialog and the draft page commands

**Files:**
- Create: `web/src/app/shared/ui/confirm-dialog.ts`
- Create: `web/src/app/shared/ui/confirm-dialog.spec.ts`
- Modify: `web/src/app/features/drafts/draft-page.ts`
- Modify: `web/src/app/features/drafts/draft-page.html`
- Create: `web/src/app/features/drafts/draft-page.spec.ts`
- Modify: `web/src/app/features/drafts/drafts.scss`

**Interfaces:**
- Consumes: Task 1 `DRAFT_REJECT_REASONS`, `draftStateLabel`, `rejectReasonLabel`, `validationFindingLabel`; Task 2 `draftActions`, `PublicationStore`, `DraftCommand`; RGW-2 `AuthService.me`; RGW-3 `DecisionHistory`.
- Produces:
  - `interface ConfirmData {title: string; consequence: string; confirm: string}` and `ConfirmDialog` (`app-confirm-dialog`), opened with `role: 'alertdialog'`, `autoFocus: 'first-tabbable'`, `restoreFocus: true`;
  - `DraftPage` with the command panel, the reason group, the dialogs, and the result region `#result` (class `result`, `tabindex="-1"`) that takes focus after each command;
  - `drafts.scss` with the panel layout and the 24px count-link rule (D6) that Task 6's axe proof removes and restores.

- [ ] **Step 1: Write the failing tests**

Create `web/src/app/shared/ui/confirm-dialog.spec.ts`:

```typescript
import { TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { firstValueFrom } from 'rxjs';
import { ConfirmDialog, type ConfirmData } from './confirm-dialog';

const DATA: ConfirmData = {
  title: 'Publish the draft of nist-sp-800-53-r5?',
  consequence: 'Publishing cannot be undone.',
  confirm: 'Publish draft',
};

describe('ConfirmDialog', () => {
  async function open() {
    const ref = TestBed.inject(MatDialog).open<ConfirmDialog, ConfirmData, boolean>(ConfirmDialog, {
      data: DATA,
      autoFocus: 'first-tabbable',
    });
    await firstValueFrom(ref.afterOpened());
    return ref;
  }

  /** The buttons of the dialog opened last; an earlier one may still be leaving the page. */
  function buttons(): HTMLButtonElement[] {
    const dialogs = document.querySelectorAll('app-confirm-dialog');
    return [...(dialogs[dialogs.length - 1]?.querySelectorAll<HTMLButtonElement>('button') ?? [])];
  }

  afterEach(() => TestBed.inject(MatDialog).closeAll());

  it('RGWUX04 RGWUX05 names the item and the consequence, with Cancel first', async () => {
    await open();
    const dialog = document.querySelector('app-confirm-dialog');
    expect(dialog?.querySelector('h2')?.textContent?.trim()).toBe(DATA.title);
    expect(dialog?.textContent).toContain(DATA.consequence);
    expect(buttons().map((b) => b.textContent?.trim())).toEqual(['Cancel', 'Publish draft']);
  });

  it('RGWUX04 closes with true only from the confirming button', async () => {
    const cancelled = await open();
    const cancelResult = firstValueFrom(cancelled.afterClosed());
    buttons()[0].click();
    expect(await cancelResult).toBe(false);

    const confirmed = await open();
    const confirmResult = firstValueFrom(confirmed.afterClosed());
    buttons()[1].click();
    expect(await confirmResult).toBe(true);
  });
});
```

Create `web/src/app/features/drafts/draft-page.spec.ts`:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { MatDialog } from '@angular/material/dialog';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';
import type { Decision, DraftDetail, DraftSummary, ReviewResponse } from '../../core/api/generated';
import type { Me } from '../../core/api/me';
import { AuthService } from '../../core/auth/auth.service';
import { APP_CONFIG } from '../../core/config/app-config';
import type { ConfirmData } from '../../shared/ui/confirm-dialog';
import { DraftPage } from './draft-page';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function operator(subjectRef: string, ...roles: string[]): Me {
  return { tenantId: 't', subjectRef, roles, tenantStatus: 'ACTIVE' };
}

function approval(subjectRef: string): Decision {
  return {
    action: 'APPROVE',
    outcome: 'SUCCEEDED',
    role: 'CATALOG_REVIEWER',
    subjectRef,
    reason: null,
    findings: [],
    decidedAt: '2026-12-01T00:00:00Z',
  };
}

function detail(state: DraftSummary['state'], history: Decision[] = []): DraftDetail {
  return {
    draft: {
      draftId: 'd-1',
      state,
      version: 1,
      createdAt: '2026-12-01T00:00:00Z',
      sourceId: 'nist-sp-800-53-r5',
      requestKey: 'r',
      parserId: 'oscal-catalog-json',
      unitCount: 2,
      sourcePublished: null,
      editionNote: null,
      proposalCounts: { aiProposed: 0, verifierFailed: 0, accepted: 1, rejected: 0 },
    },
    latestValidation: null,
    history,
  };
}

function answer(state: ReviewResponse['state']): ReviewResponse {
  return { draftId: 'd-1', state, version: 2, outcome: 'SUCCEEDED', findings: [] };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('DraftPage', () => {
  let fixture: ComponentFixture<DraftPage>;
  let backend: HttpTestingController;
  const me = signal<Me | null>(operator('reviewer-1', 'CATALOG_REVIEWER'));
  /** What the confirmation dialog was asked to say, and what the operator answers. */
  let asked: ConfirmData[];
  let confirmAnswer: boolean;

  async function render(first: DraftDetail): Promise<void> {
    asked = [];
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthService, useValue: { me } },
        {
          provide: MatDialog,
          useValue: {
            open: (_component: unknown, config: { data: ConfirmData }) => {
              asked.push(config.data);
              return { afterClosed: () => of(confirmAnswer) };
            },
          },
        },
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DraftPage);
    fixture.componentRef.setInput('draftId', 'd-1');
    await fixture.whenStable();
    backend.expectOne(DRAFT).flush(first);
    await settle();
    await fixture.whenStable();
  }

  function button(name: string): HTMLButtonElement | undefined {
    const element: HTMLElement = fixture.nativeElement;
    return [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
  }

  function text(): string {
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  }

  async function answerWith(path: string, response: ReviewResponse, reread: DraftDetail): Promise<void> {
    backend.expectOne(`${DRAFT}/${path}`).flush(response);
    await settle();
    backend.expectOne(DRAFT).flush(reread);
    await settle();
    await fixture.whenStable();
  }

  afterEach(() => {
    backend.verify();
    me.set(operator('reviewer-1', 'CATALOG_REVIEWER'));
    confirmAnswer = false;
  });

  it('RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus', async () => {
    await render(detail('DRAFT_AI_PROPOSED'));
    expect(button('Validate draft')).toBeDefined();
    expect(button('Approve draft')).toBeUndefined();
    expect(button('Publish draft…')).toBeUndefined();
    expect(button('Reject draft…')?.disabled).toBe(true);

    button('Validate draft')?.click();
    await fixture.whenStable();
    expect(button('Validate draft')?.disabled).toBe(true);
    await answerWith('validate', answer('VALIDATED'), detail('VALIDATED'));

    expect(text()).toContain('Draft validated.');
    expect(button('Approve draft')).toBeDefined();
    expect(document.activeElement).toBe((fixture.nativeElement as HTMLElement).querySelector('.result'));
  });

  it('RGWUX04 lists validation findings in words with their codes', async () => {
    await render(detail('DRAFT_AI_PROPOSED'));
    button('Validate draft')?.click();
    await answerWith(
      'validate',
      { ...answer('DRAFT_AI_PROPOSED'), outcome: 'FAILED', findings: ['PROPOSAL_UNDECIDED'] },
      detail('DRAFT_AI_PROPOSED'),
    );
    expect(text()).toContain('The draft did not pass validation and stays as it was.');
    expect(text()).toContain('Some AI proposals are not decided yet (PROPOSAL_UNDECIDED)');
  });

  it('RGWUX04 publishes only after the operator confirms in a dialog that names the draft', async () => {
    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));

    confirmAnswer = false;
    button('Publish draft…')?.click();
    await settle();
    expect(asked).toHaveLength(1);
    expect(asked[0].title).toBe('Publish the draft of nist-sp-800-53-r5?');
    expect(asked[0].consequence).toContain('Publishing cannot be undone.');
    expect(asked[0].confirm).toBe('Publish draft');
    backend.expectNone(`${DRAFT}/publish`);

    confirmAnswer = true;
    button('Publish draft…')?.click();
    await settle();
    await answerWith('publish', answer('PUBLISHED'), detail('PUBLISHED'));
    expect(text()).toContain('Draft published.');
    expect(text()).toContain('This draft is closed; no command applies to it.');
  });

  it('RGWUX04 rejects a draft only after a confirmation that names the reason', async () => {
    await render(detail('VALIDATED'));
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
    element.querySelector<HTMLInputElement>('input[type="radio"][value="SOURCE_DEFECT"]')?.click();
    await fixture.whenStable();

    confirmAnswer = true;
    button('Reject draft…')?.click();
    await settle();
    expect(asked[0].title).toBe('Reject the draft of nist-sp-800-53-r5?');
    expect(asked[0].consequence).toContain('"The source document is defective"');
    const command = backend.expectOne(`${DRAFT}/reject`);
    expect(command.request.body).toEqual({ reason: 'SOURCE_DEFECT' });
    command.flush(answer('REJECTED'));
    await settle();
    backend.expectOne(DRAFT).flush(detail('REJECTED'));
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('Draft rejected.');
  });

  it('RGWUX04 does not offer publish to the approver and says a different operator must publish', async () => {
    me.set(operator('reviewer-1', 'CATALOG_REVIEWER', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    expect(button('Publish draft…')).toBeUndefined();
    expect(text()).toContain('You approved this draft. A different operator must publish it.');
  });

  it('RGWUX04 reloads and names the state after a conflict', async () => {
    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
    confirmAnswer = true;
    button('Publish draft…')?.click();
    await settle();
    backend
      .expectOne(`${DRAFT}/publish`)
      .flush({ status: 409, code: 'PUBLICATION_CONFLICT' }, { status: 409, statusText: 'Conflict' });
    await settle();
    backend.expectOne(DRAFT).flush(detail('REJECTED'));
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('This item changed since you opened it. It is now Rejected.');
    expect(button('Publish draft…')).toBeUndefined();
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. `confirm-dialog.spec.ts` cannot resolve `./confirm-dialog`. (Once it can, the `draft-page.spec.ts` tests fail because the RGW-3 page offers no command; Step 4 shows them pass.)

- [ ] **Step 3: Implement**

Create `web/src/app/shared/ui/confirm-dialog.ts`:

```typescript
// implements: RGW-UX-04, RGW-UX-05
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MAT_DIALOG_DATA, MatDialogModule } from '@angular/material/dialog';

/** What the dialog says: the item by name, what will happen, and the words on the confirming button. */
export interface ConfirmData {
  readonly title: string;
  readonly consequence: string;
  readonly confirm: string;
}

/**
 * A confirmation step for commands that cannot be undone. Cancel comes first and takes focus, so Enter or Escape
 * never confirms by accident; the dialog closes with true only from the confirming button.
 */
@Component({
  selector: 'app-confirm-dialog',
  imports: [MatButtonModule, MatDialogModule],
  template: `
    <h2 mat-dialog-title>{{ data.title }}</h2>
    <mat-dialog-content>
      <p>{{ data.consequence }}</p>
    </mat-dialog-content>
    <mat-dialog-actions align="end">
      <button mat-button type="button" [mat-dialog-close]="false">Cancel</button>
      <button mat-flat-button type="button" [mat-dialog-close]="true">{{ data.confirm }}</button>
    </mat-dialog-actions>
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class ConfirmDialog {
  protected readonly data = inject<ConfirmData>(MAT_DIALOG_DATA);
}
```

Replace `web/src/app/features/drafts/draft-page.ts` with:

```typescript
// implements: RGW-UX-01, RGW-UX-04, RGW-UX-05
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatRadioModule } from '@angular/material/radio';
import { RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import type { RejectReason } from '../../core/api/comply-api';
import { AuthService } from '../../core/auth/auth.service';
import { ConfirmDialog, type ConfirmData } from '../../shared/ui/confirm-dialog';
import { DecisionHistory } from '../../shared/ui/decision-history';
import { DRAFT_REJECT_REASONS, draftStateLabel, rejectReasonLabel, validationFindingLabel } from '../../shared/ui/labels';
import { draftActions } from './draft-actions';
import { type DraftCommand, PublicationStore } from './publication-store';

/**
 * One draft: what it is, its latest validation, its proposals by status, its decision history and the review and
 * publication commands this operator may send now. The server checks every command again (spec section 6).
 */
@Component({
  selector: 'app-draft-page',
  imports: [DatePipe, DecisionHistory, MatButtonModule, MatRadioModule, RouterLink],
  templateUrl: './draft-page.html',
  styleUrl: './drafts.scss',
  providers: [PublicationStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftPage {
  protected readonly store = inject(PublicationStore);
  private readonly auth = inject(AuthService);
  private readonly dialog = inject(MatDialog);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();

  protected readonly reason = signal<RejectReason | null>(null);
  private readonly resultRegion = viewChild<ElementRef<HTMLElement>>('result');

  protected readonly actions = computed(() => {
    const detail = this.store.draft();
    return detail === null ? null : draftActions(detail.draft.state, this.auth.me(), detail.history);
  });
  protected readonly anyAction = computed(() => {
    const actions = this.actions();
    return actions !== null && (actions.validate || actions.approve || actions.reject || actions.publish);
  });

  protected readonly stateLabel = draftStateLabel;
  protected readonly findingLabel = validationFindingLabel;
  protected readonly rejectReasons = DRAFT_REJECT_REASONS;

  constructor() {
    effect(() => {
      const draftId = this.draftId();
      untracked(() => {
        this.reason.set(null);
        void this.store.open(draftId);
      });
    });
  }

  protected validate(): void {
    void this.run({ kind: 'validate' });
  }

  protected approve(): void {
    void this.run({ kind: 'approve' });
  }

  protected chooseReason(value: RejectReason): void {
    this.reason.set(value);
  }

  protected async publish(): Promise<void> {
    const source = this.store.draft()?.draft.sourceId ?? '';
    const confirmed = await this.confirm({
      title: `Publish the draft of ${source}?`,
      consequence:
        'It becomes a new version of the shared catalog with its accepted rules, and any earlier published draft of ' +
        'this source is superseded. Publishing cannot be undone.',
      confirm: 'Publish draft',
    });
    if (confirmed) {
      await this.run({ kind: 'publish' });
    }
  }

  protected async reject(): Promise<void> {
    const reason = this.reason();
    const source = this.store.draft()?.draft.sourceId ?? '';
    if (reason === null) {
      return;
    }
    const confirmed = await this.confirm({
      title: `Reject the draft of ${source}?`,
      consequence: `The draft closes with the reason "${rejectReasonLabel(reason)}" and can never be published.`,
      confirm: 'Reject draft',
    });
    if (confirmed) {
      await this.run({ kind: 'reject', reason });
    }
  }

  private async confirm(data: ConfirmData): Promise<boolean> {
    const ref = this.dialog.open<ConfirmDialog, ConfirmData, boolean>(ConfirmDialog, {
      data,
      autoFocus: 'first-tabbable',
      restoreFocus: true,
      role: 'alertdialog',
    });
    return (await firstValueFrom(ref.afterClosed())) === true && !this.destroyRef.destroyed;
  }

  /** Focus moves to the result once it is on screen, so a screen reader hears what happened. */
  private async run(command: DraftCommand): Promise<void> {
    await this.store.run(command);
    if (this.destroyRef.destroyed || this.store.result() === null) {
      return;
    }
    this.reason.set(null);
    afterNextRender(() => this.resultRegion()?.nativeElement.focus(), { injector: this.injector });
  }
}
```

Replace `web/src/app/features/drafts/draft-page.html` with:

```html
<p><a routerLink="/drafts">All drafts</a></p>
@if (store.loadError(); as error) {
  @if (store.draft() === null) {
    <h1>Draft</h1>
  }
  <p class="error" role="alert">{{ error.message }}</p>
}
@if (store.draft(); as detail) {
  <h1>Draft of {{ detail.draft.sourceId }}</h1>
  <dl>
    <dt>State</dt>
    <dd>{{ stateLabel(detail.draft.state) }}</dd>
    <dt>Edition</dt>
    <dd>{{ detail.draft.editionNote ?? 'Not stated' }}</dd>
    <dt>Source published</dt>
    <dd>{{ detail.draft.sourcePublished ?? 'Not stated' }}</dd>
    <dt>Units</dt>
    <dd>{{ detail.draft.unitCount }}</dd>
    <dt>Parser</dt>
    <dd><code>{{ detail.draft.parserId }}</code></dd>
    <dt>Created (UTC)</dt>
    <dd>{{ detail.draft.createdAt | date: 'yyyy-MM-dd HH:mm:ss' : 'UTC' }}</dd>
    <dt>Draft ID</dt>
    <dd><code>{{ detail.draft.draftId }}</code></dd>
  </dl>

  <h2>AI proposals</h2>
  <ul class="counts">
    <li>
      <a [routerLink]="['/drafts', detail.draft.draftId, 'proposals']" [queryParams]="{ status: 'AI_PROPOSED' }">
        Awaiting review: {{ detail.draft.proposalCounts.aiProposed }}
      </a>
    </li>
    <li>
      <a [routerLink]="['/drafts', detail.draft.draftId, 'proposals']" [queryParams]="{ status: 'VERIFIER_FAILED' }">
        Verifier failed: {{ detail.draft.proposalCounts.verifierFailed }}
      </a>
    </li>
    <li>
      <a [routerLink]="['/drafts', detail.draft.draftId, 'proposals']" [queryParams]="{ status: 'ACCEPTED' }">
        Accepted: {{ detail.draft.proposalCounts.accepted }}
      </a>
    </li>
    <li>
      <a [routerLink]="['/drafts', detail.draft.draftId, 'proposals']" [queryParams]="{ status: 'REJECTED' }">
        Rejected: {{ detail.draft.proposalCounts.rejected }}
      </a>
    </li>
  </ul>

  <h2>Latest validation</h2>
  @if (detail.latestValidation; as validation) {
    <p>
      {{ validation.outcome === 'SUCCEEDED' ? 'Passed' : 'Failed' }} on
      {{ validation.decidedAt | date: 'yyyy-MM-dd HH:mm:ss' : 'UTC' }} UTC.
    </p>
    @if (validation.findings.length > 0) {
      <ul>
        @for (finding of validation.findings; track $index) {
          <li>{{ findingLabel(finding) }} (<code>{{ finding }}</code>)</li>
        }
      </ul>
    }
  } @else {
    <p>Not validated yet.</p>
  }

  <section aria-labelledby="commands-heading">
    <h2 id="commands-heading">Review and publication</h2>
    @if (actions(); as actions) {
      @for (note of actions.notes; track note) {
        <p>{{ note }}</p>
      }
      @if (anyAction()) {
        <div class="actions">
          @if (actions.validate) {
            <button mat-flat-button type="button" [disabled]="store.busy()" (click)="validate()">Validate draft</button>
          }
          @if (actions.approve) {
            <button mat-flat-button type="button" [disabled]="store.busy()" (click)="approve()">Approve draft</button>
          }
          @if (actions.publish) {
            <button mat-flat-button type="button" [disabled]="store.busy()" (click)="publish()">Publish draft…</button>
          }
          @if (actions.reject) {
            <fieldset>
              <legend id="draft-reject-legend">Reason for rejecting the draft</legend>
              <mat-radio-group
                [value]="reason()"
                (change)="chooseReason($event.value)"
                aria-labelledby="draft-reject-legend"
              >
                @for (option of rejectReasons; track option.code) {
                  <mat-radio-button [value]="option.code">{{ option.label }}</mat-radio-button>
                }
              </mat-radio-group>
              <button
                mat-stroked-button
                type="button"
                [disabled]="reason() === null || store.busy()"
                (click)="reject()"
              >
                Reject draft…
              </button>
            </fieldset>
          }
        </div>
      }
    }
    @if (store.busy()) {
      <p role="status">Sending…</p>
    }
    <div #result tabindex="-1" role="status" class="result">
      @if (store.result(); as result) {
        <p [class.error]="!result.ok">{{ result.message }}</p>
        @if (result.findings.length > 0) {
          <ul>
            @for (finding of result.findings; track $index) {
              <li>{{ findingLabel(finding) }} (<code>{{ finding }}</code>)</li>
            }
          </ul>
        }
      }
    </div>
  </section>

  <h2>Decision history</h2>
  <app-decision-history [decisions]="detail.history" caption="Draft decision history" />
} @else if (store.loadError() === null) {
  <h1>Draft</h1>
  <p role="status">Loading…</p>
}
```

Replace `web/src/app/features/drafts/drafts.scss` with:

```scss
table {
  border-collapse: collapse;
  margin-bottom: 1rem;
}

th,
td {
  text-align: left;
  padding: 0.375rem 1rem 0.375rem 0;
  vertical-align: top;
}

dl {
  display: grid;
  grid-template-columns: max-content 1fr;
  gap: 0.25rem 1rem;
}

dt {
  font-weight: 600;
}

dd {
  margin: 0;
}

.error {
  color: var(--mat-sys-error);
}

.actions {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 1rem;
}

fieldset {
  border: none;
  padding: 0;
  margin: 0;
}

mat-radio-group {
  display: flex;
  flex-direction: column;
}

// WCAG 2.5.8: each count link is at least 24px tall, so the stacked links are not cramped targets.
.counts a {
  display: inline-block;
  min-height: 24px;
  padding-block: 0.25rem;
}
```

- [ ] **Step 4: Run the checks and the build**

Run, in order: `npm --prefix web test`, `npm --prefix web run lint`, `npm --prefix web run lint:rules`, `npm --prefix web run build`.
Expected:
- 69 tests in 17 files pass; lint is clean; "Lint rules reject all 9 raw-HTML sinks in lint-fixtures."
- The build succeeds with no budget warning. Spike: initial total 616.06 kB raw (144.34 kB transferred); the `draft-page` lazy chunk 89.99 kB raw, as it now holds the dialog and the radio group. Record the build's size table in the task report.

- [ ] **Step 5: Commit**

```bash
git add web/src/app/shared/ui/confirm-dialog.ts
git add web/src/app/shared/ui/confirm-dialog.spec.ts
git add web/src/app/features/drafts/draft-page.ts
git add web/src/app/features/drafts/draft-page.html
git add web/src/app/features/drafts/draft-page.spec.ts
git add web/src/app/features/drafts/drafts.scss
git commit -m "Validate, approve, reject and publish drafts from the draft page, with confirmation for reject and publish"
```

---

### Task 4: The RGW-3 accessibility and carry items

**Files:**
- Modify: `web/src/app/app.ts`
- Create: `web/src/app/app.spec.ts`
- Modify: `web/src/app/features/proposals/queue-page.ts`
- Modify: `web/src/app/features/proposals/queue-page.html`
- Create: `web/src/app/features/proposals/queue-page.spec.ts`
- Modify: `web/src/app/features/proposals/workbench-page.ts`
- Modify: `web/src/app/features/proposals/workbench-page.html`
- Modify: `web/src/app/features/proposals/workbench-page.spec.ts`
- Modify: `web/e2e/review.spec.ts`

**Interfaces:**
- Consumes: Task 1 `draftStateLabel`, `proposalStatusLabel`; RGW-3 `QueuePage`, `WorkbenchPage`, `ReviewStore`, `queueStep`; RGW-2 `App`, `AuthService`.
- Produces:
  - `App` moves focus to `#main` after any navigation but the first when focus is on `body` or nowhere;
  - `QueuePage` handles `j`/`k` from a host `keydown` listener only when the event target is a proposal row link, and shows a `role="alert"` error when the draft cannot be read;
  - `WorkbenchPage`: Accept with `disabledInteractive` and `aria-describedby="accept-hint"`; the `h1` (`tabindex="-1"`) focused on moving to another proposal; the own unit found by locator; the role note; the "Back to the draft" link.

- [ ] **Step 1: Write the failing tests**

Create `web/src/app/app.spec.ts`:

```typescript
import { Component, signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { App } from './app';
import { AuthService } from './core/auth/auth.service';

@Component({ template: '<button type="button">Stays</button>' })
class Page {}

describe('App', () => {
  let fixture: ComponentFixture<App>;
  let router: Router;

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          { path: 'one', component: Page },
          { path: 'two', component: Page },
        ]),
        { provide: AuthService, useValue: { me: signal(null) } },
      ],
    });
    router = TestBed.inject(Router);
    fixture = TestBed.createComponent(App);
    document.body.appendChild(fixture.nativeElement);
    await router.navigateByUrl('/one');
    await fixture.whenStable();
  });

  afterEach(() => (fixture.nativeElement as HTMLElement).remove());

  const main = () => (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('main');

  it('RGWUX05 leaves focus alone on the first page the app opens', () => {
    expect(document.activeElement).not.toBe(main());
  });

  it('RGWUX05 moves focus to main after a navigation that lost it, so the keyboard continues in the new page', async () => {
    (document.activeElement as HTMLElement | null)?.blur();
    await router.navigateByUrl('/two');
    await fixture.whenStable();
    expect(document.activeElement).toBe(main());
  });

  it('RGWUX05 does not take focus from an element that still has it after a navigation', async () => {
    const button = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('main button');
    button?.focus();
    await router.navigateByUrl('/one?again=1');
    await fixture.whenStable();
    expect(document.activeElement).toBe(button);
  });
});
```

Create `web/src/app/features/proposals/queue-page.spec.ts`:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { DraftDetail, ProposalSummary } from '../../core/api/generated';
import { APP_CONFIG } from '../../core/config/app-config';
import { QueuePage } from './queue-page';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function item(proposalId: string): ProposalSummary {
  return {
    proposalId,
    unitLocator: `nist:${proposalId}`,
    status: 'AI_PROPOSED',
    confidence: { predicate: 'HIGH', citation: 'HIGH' },
    findingCount: 0,
    stagedAt: '2026-12-01T00:00:00Z',
  };
}

const DETAIL: DraftDetail = {
  draft: {
    draftId: 'd-1',
    state: 'DRAFT_AI_PROPOSED',
    version: 1,
    createdAt: '2026-12-01T00:00:00Z',
    sourceId: 'nist-sp-800-53-r5',
    requestKey: 'r',
    parserId: 'oscal-catalog-json',
    unitCount: 2,
    sourcePublished: null,
    editionNote: null,
    proposalCounts: { aiProposed: 3, verifierFailed: 0, accepted: 0, rejected: 0 },
  },
  latestValidation: null,
  history: [],
};

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('QueuePage', () => {
  let fixture: ComponentFixture<QueuePage>;
  let backend: HttpTestingController;

  async function render(draft: () => void): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(QueuePage);
    fixture.componentRef.setInput('draftId', 'd-1');
    document.body.appendChild(fixture.nativeElement);
    // whenStable would wait for the two requests below, which only this test can answer.
    TestBed.tick();
    draft();
    backend
      .expectOne((request) => request.url === `${DRAFT}/ai-proposals`)
      .flush({ draftId: 'd-1', items: [item('p-1'), item('p-2'), item('p-3')], nextCursor: null });
    await settle();
    await fixture.whenStable();
  }

  afterEach(() => {
    backend.verify();
    (fixture.nativeElement as HTMLElement).remove();
  });

  function links(): HTMLAnchorElement[] {
    return [...(fixture.nativeElement as HTMLElement).querySelectorAll<HTMLAnchorElement>('tbody a')];
  }

  function press(target: HTMLElement, key: string): KeyboardEvent {
    const event = new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true });
    target.dispatchEvent(event);
    return event;
  }

  const found = () => backend.expectOne(DRAFT).flush(DETAIL);

  it('RGWUX05 moves between proposals with j and k while a proposal has focus, stopping at the ends', async () => {
    await render(found);
    const [first, second, third] = links();
    first.focus();
    expect(press(first, 'j').defaultPrevented).toBe(true);
    expect(document.activeElement).toBe(second);
    press(second, 'j');
    press(third, 'j');
    expect(document.activeElement).toBe(third);
    press(third, 'k');
    expect(document.activeElement).toBe(second);
  });

  it('RGWUX05 j and k do nothing while focus is outside the list', async () => {
    await render(found);
    const filter = (fixture.nativeElement as HTMLElement).querySelector<HTMLAnchorElement>('nav a');
    filter?.focus();
    const event = press(filter as HTMLElement, 'j');
    expect(event.defaultPrevented).toBe(false);
    expect(document.activeElement).toBe(filter);

    const outside = press(document.body, 'j');
    expect(outside.defaultPrevented).toBe(false);
    expect(links()).not.toContain(document.activeElement);
  });

  it('RGWUX01 still lists the proposals and says why when the draft cannot be read', async () => {
    await render(() =>
      backend.expectOne(DRAFT).flush({ status: 503, code: 'UNAVAILABLE' }, { status: 503, statusText: 'Unavailable' }),
    );
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('[role="alert"]')?.textContent?.trim()).toBe('The service is unavailable. Try again shortly.');
    expect(links()).toHaveLength(3);
  });
});
```

Replace `web/src/app/features/proposals/workbench-page.spec.ts` with:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { Me } from '../../core/api/me';
import type { DraftSummary, ProposalDetail } from '../../core/api/generated';
import { AuthService } from '../../core/auth/auth.service';
import { APP_CONFIG } from '../../core/config/app-config';
import { WorkbenchPage } from './workbench-page';

const API = 'https://api.example.test';
const DRAFT = `${API}/v1/admin/catalog-drafts/d-1`;

function operator(roles: string[]): Me {
  return { tenantId: 't', subjectRef: 'operator-1', roles, tenantStatus: 'ACTIVE' };
}

function detail(state: DraftSummary['state']) {
  return {
    draft: {
      draftId: 'd-1',
      state,
      version: 1,
      createdAt: '2026-12-01T00:00:00Z',
      sourceId: 'ecfr-title45-hipaa',
      requestKey: 'r',
      parserId: 'ecfr-full-xml',
      unitCount: 3,
      sourcePublished: '2024-10-01',
      editionNote: 'eCFR Title 45 as amended through 2024-10-01',
      proposalCounts: { aiProposed: 1, verifierFailed: 0, accepted: 0, rejected: 0 },
    },
    latestValidation: null,
    history: [],
  };
}

function proposal(status: ProposalDetail['status']): ProposalDetail {
  return {
    proposalId: 'p-1',
    draftId: 'd-1',
    unitLocator: 'ecfr:45/164/C/164.308(a)(1)(i)',
    status,
    proposal: {
      predicate: { schemaVersion: 'predicate/1', root: { op: 'fact.exists', fact: 'entity.is_covered' } },
      requiredFacts: ['entity.is_covered'],
      ambiguities: [],
      confidence: { predicate: 'HIGH', citation: 'MEDIUM' },
    },
    findings: status === 'VERIFIER_FAILED' ? [{ code: 'NOT_ENTAILED', locator: 'ecfr:45/164/C/164.308(a)(1)(i)' }] : [],
    citedUnits: [
      {
        locator: 'ecfr:45/164/C/164.308(a)(1)(i)',
        kind: 'REQUIREMENT',
        body: { designator: '(1)', text: 'A covered entity must <b>implement</b> policies.' },
      },
    ],
    history: [],
    modelId: 'gemini-test',
    promptVersion: 'rule-proposal/1',
    stagedAt: '2026-12-01T00:00:00Z',
  };
}

/** Lets awaited HTTP responses reach the store before the view is checked. */
const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('WorkbenchPage', () => {
  let fixture: ComponentFixture<WorkbenchPage>;
  let backend: HttpTestingController;
  const me = signal<Me | null>(operator(['CATALOG_REVIEWER']));

  async function render(
    status: ProposalDetail['status'],
    state: DraftSummary['state'] = 'DRAFT_AI_PROPOSED',
    answer: ProposalDetail = proposal(status),
  ) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: AuthService, useValue: { me } },
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(WorkbenchPage);
    fixture.componentRef.setInput('draftId', 'd-1');
    fixture.componentRef.setInput('proposalId', 'p-1');
    await fixture.whenStable();
    backend.expectOne(DRAFT).flush(detail(state));
    backend.expectOne(`${DRAFT}/ai-proposals/p-1`).flush(answer);
    await settle();
    await fixture.whenStable();
    expect(text()).toContain('Proposed rule');
  }

  function button(name: string): HTMLButtonElement | undefined {
    const element: HTMLElement = fixture.nativeElement;
    return [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
  }

  function text(): string {
    return (fixture.nativeElement as HTMLElement).textContent ?? '';
  }

  afterEach(() => {
    backend.verify();
    me.set(operator(['CATALOG_REVIEWER']));
  });

  /** Accept is disabled with aria-disabled and stays in the tab order, so its hint is announced (RGW-UX-05). */
  function acceptDisabled(): boolean {
    const accept = button('Accept proposal');
    expect(accept?.disabled).toBe(false);
    return accept?.getAttribute('aria-disabled') === 'true';
  }

  it('RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint', async () => {
    await render('AI_PROPOSED');
    expect(acceptDisabled()).toBe(true);
    expect(text()).toContain('Open the source text before accepting.');
    expect(button('Accept proposal')?.getAttribute('aria-describedby')).toBe('accept-hint');
    button('Accept proposal')?.focus();
    expect(document.activeElement).toBe(button('Accept proposal'));
    button('Accept proposal')?.click();
    await fixture.whenStable();
    backend.expectNone(`${DRAFT}/ai-proposals/p-1/accept`);

    const toggle = button('Show source text');
    expect(toggle?.getAttribute('aria-expanded')).toBe('false');
    toggle?.click();
    await fixture.whenStable();

    expect(button('Hide source text')?.getAttribute('aria-expanded')).toBe('true');
    expect(acceptDisabled()).toBe(false);
  });

  it('RGWUX02 shows source text as text, never as markup', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelector('#source-text b')).toBeNull();
    expect(element.querySelector('#source-text .unit-text')?.textContent).toBe(
      'A covered entity must <b>implement</b> policies.',
    );
  });

  it('RGWUX03 offers reject without a preselected reason and enables it once one is chosen', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
    expect(button('Reject proposal')?.disabled).toBe(true);

    element.querySelector<HTMLInputElement>('input[type="radio"][value="LOGIC_ERROR"]')?.click();
    await fixture.whenStable();
    expect(button('Reject proposal')?.disabled).toBe(false);
  });

  it('RGWUX03 offers only reject when the verifier failed, under a banner', async () => {
    await render('VERIFIER_FAILED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeDefined();
    expect(text()).toContain('The independent verifier found problems with this proposal.');
    expect(text()).toContain('The source does not support the rule (NOT_ENTAILED)');
  });

  it('RGWUX03 offers no command once decided, after the draft moved on, or without the reviewer role', async () => {
    await render('ACCEPTED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeUndefined();
    expect(text()).toContain('No decision can be made here: Accepted, draft AI proposed.');
    TestBed.resetTestingModule();

    await render('AI_PROPOSED', 'VALIDATED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeUndefined();
    expect(text()).toContain('No decision can be made here: Awaiting review, draft Validated.');
    TestBed.resetTestingModule();

    me.set(operator(['CATALOG_PUBLISHER']));
    await render('AI_PROPOSED');
    expect(button('Accept proposal')).toBeUndefined();
    expect(button('Reject proposal')).toBeUndefined();
    expect(text()).toContain('No decision can be made here');
  });

  it('RGWUX02 names the proposal\'s own unit by its locator, not by its position', async () => {
    const own = proposal('AI_PROPOSED');
    const supporting = { locator: 'ecfr:45/164/C/164.308', kind: 'SECTION', body: { heading: 'Administrative safeguards.' } };
    await render('AI_PROPOSED', 'DRAFT_AI_PROPOSED', { ...own, citedUnits: [supporting, ...own.citedUnits] });
    const element: HTMLElement = fixture.nativeElement;
    const sequence = [...element.querySelectorAll('#source-text h3, #source-text article > p:first-child code')].map(
      (node) => node.textContent?.trim(),
    );
    expect(sequence).toEqual([
      'This unit',
      'ecfr:45/164/C/164.308(a)(1)(i)',
      'Supporting units',
      'ecfr:45/164/C/164.308',
    ]);
  });

  it('RGWUX04 tells an operator without the reviewer role which role deciding needs', async () => {
    me.set(operator(['CATALOG_PUBLISHER']));
    await render('AI_PROPOSED');
    expect(text()).toContain('No decision can be made here: Awaiting review, draft AI proposed.');
    expect(text()).toContain('Accepting and rejecting proposals need the catalog reviewer role.');
    TestBed.resetTestingModule();

    me.set(operator(['CATALOG_REVIEWER']));
    await render('ACCEPTED');
    expect(text()).not.toContain('need the catalog reviewer role');
  });

  it('RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading', async () => {
    await render('AI_PROPOSED');
    const element: HTMLElement = fixture.nativeElement;
    button('Show source text')?.click();
    element.querySelector<HTMLInputElement>('input[type="radio"][value="LOGIC_ERROR"]')?.click();
    await fixture.whenStable();
    expect(acceptDisabled()).toBe(false);
    expect(button('Reject proposal')?.disabled).toBe(false);

    fixture.componentRef.setInput('proposalId', 'p-2');
    await fixture.whenStable();
    backend.expectOne(DRAFT).flush(detail('DRAFT_AI_PROPOSED'));
    backend.expectOne(`${DRAFT}/ai-proposals/p-2`).flush({ ...proposal('AI_PROPOSED'), proposalId: 'p-2' });
    await settle();
    await fixture.whenStable();

    expect(acceptDisabled()).toBe(true);
    expect(button('Show source text')?.getAttribute('aria-expanded')).toBe('false');
    expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
    expect(button('Reject proposal')?.disabled).toBe(true);
    expect(document.activeElement).toBe(element.querySelector('h1'));
  });

  it('RGWUX03 leaving the page during a command sends nothing more and throws nothing', async () => {
    const errors: unknown[] = [];
    const onRejection = (event: PromiseRejectionEvent) => {
      event.preventDefault();
      errors.push(event.reason);
    };
    const consoleError = vi.spyOn(console, 'error').mockImplementation((...args: unknown[]) => {
      errors.push(args);
    });
    window.addEventListener('unhandledrejection', onRejection);
    try {
      await render('AI_PROPOSED');
      button('Show source text')?.click();
      await fixture.whenStable();
      button('Accept proposal')?.click();
      const command = backend.expectOne(`${DRAFT}/ai-proposals/p-1/accept`);

      fixture.destroy();
      command.flush({});
      await settle();
      await settle();

      backend.expectNone(() => true);
      expect(errors).toEqual([]);
    } finally {
      window.removeEventListener('unhandledrejection', onRejection);
      consoleError.mockRestore();
    }
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL, with these tests failing:
- `app.spec.ts`: `RGWUX05 moves focus to main after a navigation that lost it, …` (focus stays on `body`).
- `queue-page.spec.ts`: `RGWUX05 j and k do nothing while focus is outside the list` and `RGWUX01 still lists the proposals and says why when the draft cannot be read`.
- `workbench-page.spec.ts`: `RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint` (the native `disabled` is `true`), `RGWUX02 names the proposal's own unit by its locator, not by its position`, `RGWUX04 tells an operator without the reviewer role which role deciding needs`, and `RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading`.

Record the failing test titles in the task report.

- [ ] **Step 3: Implement**

Replace `web/src/app/app.ts` with:

```typescript
// implements: RGW-WEB-02, RGW-UX-05
import { ChangeDetectionStrategy, Component, Injector, afterNextRender, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatToolbarModule } from '@angular/material/toolbar';
import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
import { filter, skip } from 'rxjs';
import { AuthService } from './core/auth/auth.service';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, MatToolbarModule, MatButtonModule],
  templateUrl: './app.html',
  styleUrl: './app.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class App {
  protected readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);

  constructor() {
    // A link that leaves the page takes focus with it, and the keyboard would start again from the top. After each
    // navigation but the first, main takes focus if nothing else holds it; a page that focuses its own heading wins.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        skip(1),
        takeUntilDestroyed(),
      )
      .subscribe(() =>
        afterNextRender(
          () => {
            if (document.activeElement === null || document.activeElement === document.body) {
              document.getElementById('main')?.focus();
            }
          },
          { injector: this.injector },
        ),
      );
  }

  /** The anchor's href resolves against <base href="/">, so following it would reload the page and sign the operator out. */
  skipToMain(event: Event): void {
    event.preventDefault();
    document.getElementById('main')?.focus();
  }

  async signOut(): Promise<void> {
    await this.auth.signOut();
    await this.router.navigateByUrl('/sign-in');
  }
}
```

Replace `web/src/app/features/proposals/queue-page.ts` with:

```typescript
// implements: RGW-UX-01, RGW-UX-05
import { DatePipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  type ElementRef,
  computed,
  effect,
  inject,
  input,
  untracked,
  viewChildren,
} from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import { toUiError } from '../../core/errors/ui-error';
import type { ProposalSummary } from '../../core/api/generated';
import { PagedList } from '../../shared/data/paged-list';
import { proposalStatusLabel } from '../../shared/ui/labels';
import { QUEUE_FILTERS, queueStep, toQueueFilter } from './queue-filter';

/**
 * One draft's AI proposals, in unit order as the server returns them. Confidence is shown but never sorted on, and
 * nothing is preselected or decided in bulk (spec section 6).
 */
@Component({
  selector: 'app-queue-page',
  imports: [DatePipe, MatButtonModule, RouterLink],
  templateUrl: './queue-page.html',
  styleUrl: './proposals.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: { '(keydown)': 'onKey($event)' },
})
export class QueuePage {
  private readonly api = inject(ComplyApi);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();
  /** From the query string (?status=); undefined opens the undecided view. */
  readonly status = input<string>();

  protected readonly filter = computed(() => toQueueFilter(this.status()));
  protected readonly filters = QUEUE_FILTERS;
  protected readonly statusLabel = proposalStatusLabel;
  protected readonly draft = rxResource({
    params: () => this.draftId(),
    stream: ({ params }) => this.api.getDraft(params),
  });
  /** The draft, or null while loading or after a failed read; reading an errored resource's value would throw. */
  protected readonly detail = computed(() => (this.draft.hasValue() ? this.draft.value() : null));
  protected readonly draftError = computed(() => (this.draft.status() === 'error' ? toUiError(this.draft.error()) : null));
  protected readonly proposals = new PagedList<ProposalSummary>((cursor) => {
    const filter = this.filter();
    return this.api.listProposals(this.draftId(), {
      status: filter === 'all' ? undefined : filter,
      cursor,
      limit: 50,
    });
  });
  private readonly rowLinks = viewChildren<ElementRef<HTMLAnchorElement>>('rowLink');

  constructor() {
    effect(() => {
      this.draftId();
      this.filter();
      untracked(() => this.proposals.start());
    });
  }

  /** j and k act only while a proposal link has focus, so they never fire elsewhere on the page (WCAG 2.1.4). */
  protected onKey(event: KeyboardEvent): void {
    const step = queueStep(event);
    const links = this.rowLinks().map((ref) => ref.nativeElement);
    const current = links.findIndex((link) => link === event.target);
    if (step === null || current === -1) {
      return;
    }
    event.preventDefault();
    links[Math.min(Math.max(current + step, 0), links.length - 1)].focus();
  }
}
```

Replace `web/src/app/features/proposals/queue-page.html` with:

```html
<p><a [routerLink]="['/drafts', draftId()]">Back to the draft</a></p>
<h1>AI proposals</h1>
@if (draftError(); as error) {
  <p class="error" role="alert">{{ error.message }}</p>
}
@if (detail(); as detail) {
  <p class="context">Draft of {{ detail.draft.sourceId }} · {{ detail.draft.editionNote ?? 'edition not stated' }}</p>
}

<nav aria-label="Filter proposals by status">
  <ul class="filters">
    @for (option of filters; track option.value) {
      <li>
        <a
          [routerLink]="[]"
          [queryParams]="{ status: option.value }"
          [attr.aria-current]="filter() === option.value ? 'page' : null"
        >
          {{ option.label }}
          @if (detail(); as detail) {
            @let count = option.count(detail.draft.proposalCounts);
            @if (count !== null) {
              ({{ count }})
            }
          }
        </a>
      </li>
    }
  </ul>
</nav>

<p class="hint">In the list, press j and k to move between proposals; Enter opens one.</p>

@if (proposals.error(); as error) {
  <p class="error" role="alert">{{ error.message }}</p>
}
@if (proposals.loaded() && proposals.items().length === 0) {
  <p>No proposals match this filter.</p>
}
@if (proposals.items().length > 0) {
  <table>
    <caption class="visually-hidden">Proposals</caption>
    <thead>
      <tr>
        <th scope="col">Unit</th>
        <th scope="col">Status</th>
        <th scope="col">Predicate confidence</th>
        <th scope="col">Citation confidence</th>
        <th scope="col">Findings</th>
        <th scope="col">Staged (UTC)</th>
      </tr>
    </thead>
    <tbody>
      @for (item of proposals.items(); track item.proposalId) {
        <tr>
          <th scope="row">
            <a #rowLink [routerLink]="['/drafts', draftId(), 'proposals', item.proposalId]">
              <code>{{ item.unitLocator }}</code>
            </a>
          </th>
          <td>{{ statusLabel(item.status) }}</td>
          <td>{{ item.confidence.predicate }}</td>
          <td>{{ item.confidence.citation }}</td>
          <td>{{ item.findingCount }}</td>
          <td>{{ item.stagedAt | date: 'yyyy-MM-dd HH:mm' : 'UTC' }}</td>
        </tr>
      }
    </tbody>
  </table>
}
@if (proposals.nextCursor() !== null) {
  <button mat-stroked-button type="button" (click)="proposals.more()" [disabled]="proposals.loading()">
    Load more proposals
  </button>
}
@if (proposals.loading()) {
  <p role="status">Loading…</p>
}
```

Replace `web/src/app/features/proposals/workbench-page.ts` with:

```typescript
// implements: RGW-UX-02, RGW-UX-03, RGW-UX-04, RGW-UX-05
import { DatePipe, JsonPipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
  DestroyRef,
  type ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
  viewChild,
} from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatRadioModule } from '@angular/material/radio';
import { RouterLink } from '@angular/router';
import type { RejectReason } from '../../core/api/comply-api';
import { AuthService } from '../../core/auth/auth.service';
import { DecisionHistory } from '../../shared/ui/decision-history';
import { FINDING_LABELS, REJECT_REASONS, draftStateLabel, proposalStatusLabel } from '../../shared/ui/labels';
import { PredicateTree } from './predicate-tree';
import { type ReviewCommand, ReviewStore } from './review-store';
import { readProposal, unitText } from './rule-proposal';

/**
 * The review workbench: the source on the left, the proposed rule on the right, the decision and its history below.
 * The server decides what is allowed; the page only hides commands that would certainly be refused (spec section 6).
 */
@Component({
  selector: 'app-workbench-page',
  imports: [DatePipe, DecisionHistory, JsonPipe, MatButtonModule, MatRadioModule, PredicateTree, RouterLink],
  templateUrl: './workbench-page.html',
  styleUrl: './proposals.scss',
  providers: [ReviewStore],
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class WorkbenchPage {
  protected readonly store = inject(ReviewStore);
  private readonly auth = inject(AuthService);
  private readonly injector = inject(Injector);
  private readonly destroyRef = inject(DestroyRef);
  /** From the route (:draftId and :proposalId). */
  readonly draftId = input.required<string>();
  readonly proposalId = input.required<string>();

  protected readonly sourceOpen = signal(false);
  protected readonly rawOpen = signal(false);
  protected readonly reason = signal<RejectReason | null>(null);
  private readonly resultRegion = viewChild<ElementRef<HTMLElement>>('result');
  private readonly heading = viewChild<ElementRef<HTMLElement>>('heading');
  private opened = false;

  protected readonly view = computed(() => {
    const proposal = this.store.proposal();
    return proposal === null ? null : readProposal(proposal.proposal);
  });
  /** The proposal's own unit first, found by its locator, then the supporting units; each group gets one heading. */
  protected readonly units = computed(() => {
    const proposal = this.store.proposal();
    if (proposal === null) {
      return [];
    }
    const entries = proposal.citedUnits.map((unit) => ({
      unit,
      text: unitText(unit),
      own: unit.locator === proposal.unitLocator,
    }));
    const ordered = [...entries.filter((entry) => entry.own), ...entries.filter((entry) => !entry.own)];
    return ordered.map((entry, index) => {
      const groupStart = index === 0 || ordered[index - 1].own !== entry.own;
      return { ...entry, heading: groupStart ? (entry.own ? 'This unit' : 'Supporting units') : null };
    });
  });
  protected readonly isReviewer = computed(() => this.auth.me()?.roles.includes('CATALOG_REVIEWER') ?? false);
  /** Only a reviewer can decide, and only while the draft is still collecting AI proposals. */
  private readonly canDecide = computed(
    () => this.isReviewer() && this.store.draft()?.draft.state === 'DRAFT_AI_PROPOSED',
  );
  protected readonly showAccept = computed(() => this.canDecide() && this.store.proposal()?.status === 'AI_PROPOSED');
  protected readonly showReject = computed(() => {
    const status = this.store.proposal()?.status;
    return this.canDecide() && (status === 'AI_PROPOSED' || status === 'VERIFIER_FAILED');
  });

  protected readonly statusLabel = proposalStatusLabel;
  protected readonly stateLabel = draftStateLabel;
  protected readonly findingLabels = FINDING_LABELS;
  protected readonly rejectReasons = REJECT_REASONS;

  constructor() {
    effect(() => {
      const draftId = this.draftId();
      const proposalId = this.proposalId();
      untracked(() => {
        this.sourceOpen.set(false);
        this.rawOpen.set(false);
        this.reason.set(null);
        void this.store.open(draftId, proposalId);
        // Moving to another proposal keeps this page, so focus would fall to the body; the heading takes it instead.
        if (this.opened) {
          afterNextRender(() => this.heading()?.nativeElement.focus(), { injector: this.injector });
        }
        this.opened = true;
      });
    });
  }

  /** Accept stays focusable while disabled so its hint is announced; a click then does nothing. */
  protected accept(): void {
    if (this.sourceOpen() && !this.store.busy()) {
      void this.run({ kind: 'accept' });
    }
  }

  protected reject(): void {
    const reason = this.reason();
    if (reason !== null) {
      void this.run({ kind: 'reject', reason });
    }
  }

  protected chooseReason(value: RejectReason): void {
    this.reason.set(value);
  }

  /** Focus moves to the result once it is on screen, so a screen reader hears what happened. */
  private async run(command: ReviewCommand): Promise<void> {
    await this.store.decide(command);
    // Nothing to focus when the page was left meanwhile, or when the command stopped without a result.
    if (this.destroyRef.destroyed || this.store.result() === null) {
      return;
    }
    afterNextRender(() => this.resultRegion()?.nativeElement.focus(), { injector: this.injector });
  }
}
```

Replace `web/src/app/features/proposals/workbench-page.html` with:

```html
<p>
  <a [routerLink]="['/drafts', draftId(), 'proposals']">Back to the proposals</a>
</p>
<h1 #heading tabindex="-1">Review proposal</h1>

@if (store.loadError(); as error) {
  <p class="error" role="alert">{{ error.message }}</p>
}

@if (store.proposal(); as proposal) {
  @if (store.draft(); as detail) {
    <p class="context">
      <code>{{ proposal.unitLocator }}</code> · {{ statusLabel(proposal.status) }} · draft of {{ detail.draft.sourceId }},
      {{ stateLabel(detail.draft.state) }}
    </p>

    @if (proposal.status === 'VERIFIER_FAILED') {
      <p class="banner" role="note">
        The independent verifier found problems with this proposal. It can be rejected but not accepted.
      </p>
    }

    <div class="panels">
      <section aria-labelledby="source-heading">
        <h2 id="source-heading">Source</h2>
        <dl>
          <dt>Source</dt>
          <dd>{{ detail.draft.sourceId }}</dd>
          <dt>Edition</dt>
          <dd>{{ detail.draft.editionNote ?? 'Not stated' }}</dd>
          <dt>Published</dt>
          <dd>{{ detail.draft.sourcePublished ?? 'Not stated' }}</dd>
        </dl>
        <button
          mat-stroked-button
          type="button"
          aria-controls="source-text"
          [attr.aria-expanded]="sourceOpen()"
          (click)="sourceOpen.set(!sourceOpen())"
        >
          {{ sourceOpen() ? 'Hide source text' : 'Show source text' }}
        </button>
        <div id="source-text" [hidden]="!sourceOpen()">
          @for (entry of units(); track entry.unit.locator) {
            @if (entry.heading; as heading) {
              <h3>{{ heading }}</h3>
            }
            <article>
              <p><code>{{ entry.unit.locator }}</code></p>
              @if (entry.unit.body === null) {
                <p>The source text for this unit is not stored.</p>
              } @else {
                @if (entry.text.heading; as heading) {
                  <h4>{{ heading }}</h4>
                }
                @if (entry.text.text; as words) {
                  <p class="unit-text">{{ words }}</p>
                }
              }
            </article>
          }
        </div>
      </section>

      <section aria-labelledby="rule-heading">
        <h2 id="rule-heading">Proposed rule</h2>
        @if (view(); as rule) {
          <h3>Applies when</h3>
          <app-predicate-tree [predicate]="rule.predicate" />
          <button
            mat-button
            type="button"
            aria-controls="raw-ast"
            [attr.aria-expanded]="rawOpen()"
            (click)="rawOpen.set(!rawOpen())"
          >
            {{ rawOpen() ? 'Hide raw AST' : 'Show raw AST' }}
          </button>
          <pre id="raw-ast" [hidden]="!rawOpen()">{{ rule.predicate | json }}</pre>

          <h3>Required facts</h3>
          @if (rule.requiredFacts.length > 0) {
            <ul>
              @for (fact of rule.requiredFacts; track fact) {
                <li><code>{{ fact }}</code></li>
              }
            </ul>
          } @else {
            <p>None.</p>
          }

          <h3>Ambiguities the model noted</h3>
          @if (rule.ambiguities.length > 0) {
            <ul>
              @for (ambiguity of rule.ambiguities; track $index) {
                <li>{{ ambiguity }}</li>
              }
            </ul>
          } @else {
            <p>None.</p>
          }

          <h3>Model confidence</h3>
          <dl>
            <dt>Predicate</dt>
            <dd>{{ rule.predicateConfidence }}</dd>
            <dt>Citation</dt>
            <dd>{{ rule.citationConfidence }}</dd>
            <dt>Model</dt>
            <dd>{{ proposal.modelId ?? 'Not recorded' }}</dd>
            <dt>Prompt version</dt>
            <dd>{{ proposal.promptVersion ?? 'Not recorded' }}</dd>
            <dt>Staged (UTC)</dt>
            <dd>{{ proposal.stagedAt | date: 'yyyy-MM-dd HH:mm:ss' : 'UTC' }}</dd>
          </dl>
        }
      </section>
    </div>

    <section aria-labelledby="decision-heading">
      <h2 id="decision-heading">Decision</h2>
      <h3>Verifier findings</h3>
      @if (proposal.findings.length > 0) {
        <ul>
          @for (finding of proposal.findings; track $index) {
            <li>
              {{ findingLabels[finding.code] }} (<code>{{ finding.code }}</code>) at <code>{{ finding.locator }}</code>
            </li>
          }
        </ul>
      } @else {
        <p>No findings.</p>
      }

      @if (showAccept() || showReject()) {
        <div class="actions">
          @if (showAccept()) {
            <div>
              <button
                mat-flat-button
                type="button"
                [disabled]="!sourceOpen() || store.busy()"
                disabledInteractive
                [attr.aria-describedby]="sourceOpen() ? null : 'accept-hint'"
                (click)="accept()"
              >
                Accept proposal
              </button>
              @if (!sourceOpen()) {
                <p id="accept-hint">Open the source text before accepting.</p>
              }
            </div>
          }
          @if (showReject()) {
            <fieldset>
              <legend id="reject-legend">Reason for rejecting</legend>
              <mat-radio-group [value]="reason()" (change)="chooseReason($event.value)" aria-labelledby="reject-legend">
                @for (option of rejectReasons; track option.code) {
                  <mat-radio-button [value]="option.code">{{ option.label }}</mat-radio-button>
                }
              </mat-radio-group>
              <button mat-stroked-button type="button" [disabled]="reason() === null || store.busy()" (click)="reject()">
                Reject proposal
              </button>
            </fieldset>
          }
        </div>
      } @else {
        <p>No decision can be made here: {{ statusLabel(proposal.status) }}, draft {{ stateLabel(detail.draft.state) }}.</p>
        @if (!isReviewer()) {
          <p>Accepting and rejecting proposals need the catalog reviewer role.</p>
        }
      }

      @if (store.busy()) {
        <p role="status">Sending…</p>
      }
      <div #result tabindex="-1" role="status" class="result">
        @if (store.result(); as result) {
          <p [class.error]="!result.ok">{{ result.message }}</p>
          @if (result.next !== undefined) {
            @if (result.next; as next) {
              <p><a [routerLink]="['/drafts', draftId(), 'proposals', next]">Next proposal to review</a></p>
            } @else {
              <p>All proposals in this draft are decided.</p>
              <p><a [routerLink]="['/drafts', draftId()]">Back to the draft</a></p>
            }
          }
        }
      </div>
    </section>

    <section aria-labelledby="history-heading">
      <h2 id="history-heading">Decision history</h2>
      <app-decision-history [decisions]="proposal.history" caption="Proposal decision history" />
    </section>
  }
} @else if (store.loadError() === null) {
  <p role="status">Loading…</p>
}
```

- [ ] **Step 4: Run the unit tests and lint**

Run: `npm --prefix web test`, then `npm --prefix web run lint`.
Expected: 78 tests in 19 files pass; lint is clean.

- [ ] **Step 5: Update the fake review journey**

Replace `web/e2e/review.spec.ts` with:

```typescript
import { expect, type Page, test } from '@playwright/test';
import { installFakes, signIn, watchCspViolations } from './fakes';

const HIPAA = '/drafts/d-hipaa-0001';

async function showSource(page: Page): Promise<void> {
  await page.getByRole('button', { name: 'Show source text' }).click();
  await expect(page.getByRole('button', { name: 'Hide source text' })).toHaveAttribute('aria-expanded', 'true');
}

test('RGWUX01 RGWUX02 RGWUX03 an operator reviews a draft from the list to the last proposal', async ({ page }) => {
  const violations = await watchCspViolations(page);
  const fakes = await installFakes(page, [200], { catalog: true });
  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'nist-sp-800-53-r5-oscal' })).toBeVisible();
  await page.getByRole('link', { name: 'ecfr-title45-hipaa' }).click();
  await expect(page.getByRole('heading', { name: 'Draft of ecfr-title45-hipaa' })).toBeVisible();
  await page.getByRole('link', { name: 'Awaiting review: 2' }).click();

  await expect(page).toHaveURL(/\/drafts\/d-hipaa-0001\/proposals\?status=AI_PROPOSED$/);
  const rows = page.getByRole('table', { name: 'Proposals' }).getByRole('link');
  await expect(rows).toHaveText(['ecfr:45/164/C/164.308(a)(1)(i)', 'ecfr:45/164/C/164.308(a)(1)(ii)(A)']);
  // j and k act only inside the list (WCAG 2.1.4): from a filter link they move nothing.
  await page.getByRole('link', { name: 'Awaiting review (2)' }).focus();
  await page.keyboard.press('j');
  await expect(page.getByRole('link', { name: 'Awaiting review (2)' })).toBeFocused();
  await rows.nth(0).focus();
  await expect(rows.nth(0)).toBeFocused();
  await page.keyboard.press('j');
  await expect(rows.nth(1)).toBeFocused();
  await page.keyboard.press('j');
  await expect(rows.nth(1)).toBeFocused();
  await page.keyboard.press('k');
  await expect(rows.nth(0)).toBeFocused();
  await page.keyboard.press('Enter');

  await expect(page).toHaveURL(`${HIPAA}/proposals/p-0001`);
  await expect(page.getByRole('heading', { name: 'Proposed rule' })).toBeVisible();
  await expect(page.getByText('Whether <b>security violations</b> include attempted violations is not stated.')).toBeVisible();
  await expect(page.locator('main b')).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toBeDisabled();
  await showSource(page);
  await expect(page.getByRole('heading', { name: '(i) Standard: Security management process.' })).toBeVisible();
  await expect(page.getByRole('heading', { name: '§ 164.308 Administrative safeguards.' })).toBeVisible();
  await expect(page.locator('main a[href^="http"]')).toHaveCount(0);

  await page.getByRole('button', { name: 'Accept proposal' }).click();
  await expect(page.getByText('Proposal accepted.')).toBeVisible();
  await expect(page.locator('.result')).toBeFocused();
  await expect(page.locator('.context')).toContainText('Accepted');
  await page.getByRole('link', { name: 'Next proposal to review' }).click();

  await expect(page).toHaveURL(`${HIPAA}/proposals/p-0002`);
  await expect(page.getByRole('heading', { name: 'Review proposal' })).toBeFocused();
  await page.getByRole('radio', { name: 'The logic is wrong' }).check();
  await page.getByRole('button', { name: 'Reject proposal' }).click();
  await expect(page.getByText('Proposal rejected.')).toBeVisible();
  await page.getByRole('link', { name: 'Next proposal to review' }).click();

  await expect(page).toHaveURL(`${HIPAA}/proposals/p-0003`);
  await expect(page.getByRole('note')).toContainText('The independent verifier found problems with this proposal.');
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await page.getByRole('radio', { name: 'The source does not support this rule' }).check();
  await page.getByRole('button', { name: 'Reject proposal' }).click();
  await expect(page.getByText('All proposals in this draft are decided.')).toBeVisible();
  await expect(page.getByRole('link', { name: 'Back to the draft' })).toHaveAttribute('href', HIPAA);

  await expect.poll(() => fakes.commands).toEqual([
    { path: `/v1/admin/catalog-drafts/d-hipaa-0001/ai-proposals/p-0001/accept`, body: null },
    { path: `/v1/admin/catalog-drafts/d-hipaa-0001/ai-proposals/p-0002/reject`, body: { reason: 'LOGIC_ERROR' } },
    { path: `/v1/admin/catalog-drafts/d-hipaa-0001/ai-proposals/p-0003/reject`, body: { reason: 'NOT_ENTAILED' } },
  ]);
  expect(violations).toEqual([]);
});

test('RGWUX03 commands are disabled while in flight and nothing shows as decided before the answer', async ({ page }) => {
  const fakes = await installFakes(page, [200], { catalog: true, holdCommands: true });
  await signIn(page, `${HIPAA}/proposals/p-0001`);
  await showSource(page);
  await page.getByRole('radio', { name: 'Out of scope' }).check();
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toBeEnabled();

  await page.getByRole('button', { name: 'Accept proposal' }).click();
  await expect(page.getByText('Sending…')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toBeDisabled();
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toBeDisabled();
  await expect(page.locator('.context')).toContainText('Awaiting review');
  await expect(page.getByText('Proposal accepted.')).toHaveCount(0);
  await expect.poll(() => fakes.commands).toHaveLength(1);

  fakes.releaseCommands();
  await expect(page.getByText('Proposal accepted.')).toBeVisible();
  await expect(page.getByText('Sending…')).toHaveCount(0);
});

test('RGWUX03 a conflict names the state the item is in now', async ({ page }) => {
  await installFakes(page, [200], { catalog: true, concurrentUpdateOn: 'p-0001' });
  await signIn(page, `${HIPAA}/proposals/p-0001`);
  await showSource(page);

  await page.getByRole('button', { name: 'Accept proposal' }).click();

  await expect(page.getByText('This item changed since you opened it. It is now Accepted (draft: AI proposed).')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Proposal decision history' })).toContainText('reviewer-2');
});

test('RGWUX01 the queue says when AI proposals are off', async ({ page }) => {
  await installFakes(page, [200], { catalog: true, proposalsDisabled: true });
  await signIn(page, `${HIPAA}/proposals`);

  await expect(page.getByRole('alert')).toHaveText('AI proposals are off in this environment.');
  await expect(page.getByText('No proposals match this filter.')).toHaveCount(0);
});

test('RGWUX03 an operator without the reviewer role sees no commands', async ({ page }) => {
  await installFakes(page, [200], { catalog: true, roles: ['CATALOG_PUBLISHER'] });
  await signIn(page, `${HIPAA}/proposals/p-0001`);

  await expect(page.getByText('No decision can be made here: Awaiting review, draft AI proposed.')).toBeVisible();
  await expect(page.getByText('Accepting and rejecting proposals need the catalog reviewer role.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toHaveCount(0);
});
```

These are the changed assertions of this plan (PROC-04, D11). Copy this list into the task report:

- `web/e2e/review.spec.ts`, `RGWUX01 RGWUX02 RGWUX03 an operator reviews a draft from the list to the last proposal`:
  - The first `j` was pressed with focus wherever the page left it, and the first row had to be focused after it. Now the "Awaiting review (2)" filter link is focused, `j` is pressed, and the filter link must still be focused; then the first row is focused directly and must be focused. This follows D6: `j`/`k` act only inside the list (WCAG 2.1.4). The row-to-row checks after it are unchanged.
  - Added: one more `j` on the last row keeps it focused; the heading `Review proposal` is focused after "Next proposal to review"; the "Back to the draft" link points at the draft.
  - `expect(fakes.commands).toEqual([...])` becomes `await expect.poll(() => fakes.commands).toEqual([...])`, with the same three commands. This fixes the RGW-3 race; the expected value is unchanged.
- The same file, `RGWUX03 commands are disabled while in flight and nothing shows as decided before the answer`: `expect(fakes.commands).toHaveLength(1)` becomes `await expect.poll(() => fakes.commands).toHaveLength(1)`.
- The same file, `RGWUX03 an operator without the reviewer role sees no commands`: added the role note check only.
- `web/src/app/features/proposals/workbench-page.spec.ts`, `RGWUX02 keeps accept disabled until the source text is opened`, renamed `RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint`: `expect(button('Accept proposal')?.disabled).toBe(true)` and `.toBe(false)` become `expect(acceptDisabled()).toBe(true)` and `.toBe(false)`. `acceptDisabled()` first requires the native `disabled` to be `false`, then reads `aria-disabled`. Added: the `aria-describedby` hint, focus on the disabled button, and no request after clicking it. Three new tests follow in the same file.

- [ ] **Step 6: Run every fake Playwright test**

Run: `npm --prefix web run e2e:image`, then `npm --prefix web run e2e` (both with `DOCKER_HOST` as in Build commands, sandbox off).
Expected: 18 passed (headers 7, sign-in 6, review 5).

- [ ] **Step 7: Commit**

```bash
git add web/src/app/app.ts
git add web/src/app/app.spec.ts
git add web/src/app/features/proposals/queue-page.ts
git add web/src/app/features/proposals/queue-page.html
git add web/src/app/features/proposals/queue-page.spec.ts
git add web/src/app/features/proposals/workbench-page.ts
git add web/src/app/features/proposals/workbench-page.html
git add web/src/app/features/proposals/workbench-page.spec.ts
git add web/e2e/review.spec.ts
git commit -m "Keep keyboard focus and shortcuts inside what the operator is using, and explain the reviewer role"
```

---

### Task 5: The journey API on Testcontainers

**Files:**
- Modify: `platform/comply-api/pom.xml` (append a `<profiles>` section before `</project>`)
- Create: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ReviewJourneyServer.java`

**Interfaces:**
- Consumes (all existing test code): `ApiTestDatabase.DB` (with `seedTenant`), `ApiTestDatabase.OPERATOR_TENANT`, `ApiTestDatabase.properties()`, `AiTestConfiguration`, `TestTenantAuthenticator.tokenFor(tenant, subject, roles...)` (comply-api); `new ReviewSeeds(ApiTestDatabase.DB).nistDraft().draftId()`, `ScriptedModelGateway` (the bean): `reset()`, `answer(AgentStage, …)`, static, `impact(...)`, `proposal(locator)`, `PASS` (comply-adapters test-jar).
- Produces:
  - the Maven profile `comply-journey`;
  - `GET http://127.0.0.1:8093/health` → `200 {}`; `POST http://127.0.0.1:8093/drafts` → `200 {"draftId": "<uuid>", "proposalId": "<uuid>"}`;
  - the API on `127.0.0.1:8092` with CORS for `http://localhost:8082`.

- [ ] **Step 1: Add the profile**

In `platform/comply-api/pom.xml`, insert this immediately before the closing `</project>` (after `</build>`), indented as shown:

```xml
    <profiles>
        <!-- implements: RGW-UX-04, RGW-UX-05 -->
        <profile>
            <id>comply-journey</id>
            <build>
                <plugins>
                    <plugin>
                        <groupId>org.codehaus.mojo</groupId>
                        <artifactId>exec-maven-plugin</artifactId>
                        <version>3.5.0</version>
                        <executions>
                            <!-- Bound to test-compile in this module only, as comply-load is in the worker: a bare exec:java
                                 with -am would also run in the parent pom, which has no main class. -->
                            <execution>
                                <id>review-journey-server</id>
                                <phase>test-compile</phase>
                                <goals>
                                    <goal>java</goal>
                                </goals>
                            </execution>
                        </executions>
                        <configuration>
                            <mainClass>io.github.mjh5153.comply.runtime.api.ReviewJourneyServer</mainClass>
                            <classpathScope>test</classpathScope>
                            <cleanupDaemonThreads>false</cleanupDaemonThreads>
                            <systemProperties>
                                <!-- Same Docker API version the parent gives failsafe, so Testcontainers talks to a current daemon. -->
                                <systemProperty>
                                    <key>api.version</key>
                                    <value>1.44</value>
                                </systemProperty>
                            </systemProperties>
                        </configuration>
                    </plugin>
                </plugins>
            </build>
        </profile>
    </profiles>
```

- [ ] **Step 2: Run it to see it fail**

Run the Journey API command (Build commands) in the foreground.
Expected: BUILD FAILURE from `exec-maven-plugin` with `java.lang.ClassNotFoundException: io.github.mjh5153.comply.runtime.api.ReviewJourneyServer`.

- [ ] **Step 3: Add the server**

Create `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ReviewJourneyServer.java`:

```java
package io.github.mjh5153.comply.runtime.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.testing.ScriptedModelGateway;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The API the review journey (web/e2e-journey) runs against: one PostgreSQL container, the API under the test profile on
 * 127.0.0.1:8092 with AI proposals on and the model replaced by {@link ScriptedModelGateway} (no Vertex call), and a seed
 * endpoint on 127.0.0.1:8093. POST /drafts makes a fresh NIST draft and stages one AI proposal on it through the API's
 * own run endpoint, so the proposal is a real rule-proposal/1 record; it answers {"draftId", "proposalId"}. GET /health
 * answers 200 once both are up. Nothing binds beyond localhost and nothing leaves the machine.
 */
@Implements({"RGW-UX-04", "RGW-UX-05"})
public final class ReviewJourneyServer {
    static final int API_PORT = 8092;
    static final int SEED_PORT = 8093;
    static final String WEB_ORIGIN = "http://localhost:8082";
    private static final String API = "http://127.0.0.1:" + API_PORT;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SEEDER = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "journey-seeder",
            "CATALOG_REVIEWER");

    private ReviewJourneyServer() {
    }

    public static void main(String[] args) throws Exception {
        ApiTestDatabase.DB.seedTenant(ApiTestDatabase.OPERATOR_TENANT, "ACTIVE");
        List<String> arguments = new ArrayList<>(List.of(
                "--server.port=" + API_PORT,
                "--server.address=127.0.0.1",
                "--COMPLY_MANAGEMENT_PORT=0",
                "--COMPLY_WEB_ORIGINS=" + WEB_ORIGIN,
                "--comply.ai.proposals.enabled=true"));
        for (Map.Entry<String, Object> property : ApiTestDatabase.properties().entrySet()) {
            arguments.add("--" + property.getKey() + "=" + property.getValue());
        }
        ConfigurableApplicationContext api = new SpringApplicationBuilder(ComplyApiApplication.class,
                AiTestConfiguration.class)
                .profiles("test")
                .run(arguments.toArray(String[]::new));
        ScriptedModelGateway model = api.getBean(ScriptedModelGateway.class);
        ReviewSeeds seeds = new ReviewSeeds(ApiTestDatabase.DB);
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

        HttpServer seed = HttpServer.create(new InetSocketAddress("127.0.0.1", SEED_PORT), 0);
        seed.createContext("/health", exchange -> answer(exchange, 200, "{}"));
        seed.createContext("/drafts", exchange -> {
            if (!exchange.getRequestMethod().equals("POST")) {
                answer(exchange, 405, "{}");
                return;
            }
            try {
                answer(exchange, 200, seedDraft(seeds, model, client));
            } catch (IOException | RuntimeException e) {
                answer(exchange, 500, JSON.writeValueAsString(Map.of("error", e.toString())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                answer(exchange, 500, "{}");
            }
        });
        seed.start();
        System.out.println("Review journey API on " + API + ", seeds on http://127.0.0.1:" + SEED_PORT);

        CountDownLatch stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            seed.stop(0);
            api.close();
            stopped.countDown();
        }, "journey-stop"));
        stopped.await();
    }

    /** One seed at a time: the scripted model answers in order, so two concurrent runs would take each other's answers. */
    private static synchronized String seedDraft(ReviewSeeds seeds, ScriptedModelGateway model, HttpClient client)
            throws IOException, InterruptedException {
        UUID draft = seeds.nistDraft().draftId();
        model.reset();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.PASS);
        HttpResponse<String> run = client.send(HttpRequest.newBuilder(
                        URI.create(API + "/v1/admin/catalog-drafts/" + draft + "/ai-proposals"))
                .header("Authorization", "Bearer " + SEEDER)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        JsonNode staged = JSON.readTree(run.body());
        if (run.statusCode() != 200 || !staged.path("state").asText().equals("STAGED")
                || staged.path("proposalIds").size() != 1) {
            throw new IllegalStateException("the AI run did not stage one proposal: " + run.statusCode());
        }
        return JSON.writeValueAsString(Map.of("draftId", draft.toString(),
                "proposalId", staged.get("proposalIds").get(0).asText()));
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
```

- [ ] **Step 4: Start it and check it**

1. Start the Journey API command in the background. Wait until `curl -fsS http://127.0.0.1:8093/health` prints `{}`.
2. `curl -fsS -X POST http://127.0.0.1:8093/drafts` twice. Expected: two answers `{"draftId":"…","proposalId":"…"}` with different `draftId`s.
3. `curl -s -o /dev/null -w '%{http_code}\n' -X OPTIONS http://127.0.0.1:8092/v1/me -H 'Origin: http://localhost:8082' -H 'Access-Control-Request-Method: GET' -H 'Access-Control-Request-Headers: authorization'` prints `200`, and the same request with `-D -` shows `Access-Control-Allow-Origin: http://localhost:8082`.
4. The same preflight with `Origin: http://localhost:9999` is refused (`403`, no `Access-Control-Allow-Origin`).
5. `lsof -nP -iTCP:8092 -sTCP:LISTEN` and `lsof -nP -iTCP:8093 -sTCP:LISTEN` show `127.0.0.1` only.

Record the outputs (without any bearer value) in the task report. Then stop the server and check that `pgrep -fl Pcomply-journey` prints nothing.

- [ ] **Step 5: Run the full Java build**

Run the Java normal command.
Expected: BUILD SUCCESS. The profile is off by default, so the build does not start the server.

- [ ] **Step 6: Commit**

```bash
git add platform/comply-api/pom.xml
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ReviewJourneyServer.java
git commit -m "Add a local journey API on Testcontainers with a scripted model and a seed endpoint"
```

---

### Task 6: The Playwright journey against the real API, with axe, and its CI job

**Files:**
- Modify: `web/package.json`
- Modify: `web/package-lock.json` (by `npm install` only)
- Modify: `web/e2e/fakes.ts`
- Create: `web/e2e-journey/journey.ts`
- Create: `web/e2e-journey/journey.spec.ts`
- Create: `web/playwright.journey.config.ts`
- Modify: `web/.gitignore`
- Modify: `web/README.md`
- Modify: `.github/workflows/ci.yml` (append only)

**Interfaces:**
- Consumes: Task 5's journey API; the pages from Tasks 1 to 4; RGW-3 `signIn`, `installFakes`.
- Produces:
  - `installIdentityFakes(page): Promise<{refreshCount: () => number}>` in `web/e2e/fakes.ts`; `installFakes` now calls it, with the same signature and results as before;
  - `web/e2e-journey/journey.ts`: `API_ORIGIN`, `REVIEWER`, `SECOND_REVIEWER`, `PUBLISHER`, `Operator`, `Seeded`, `seedDraft()`, `command(operator, path, body?)`, `openAs(browser, operator, path)`, `operatorRoute(page, operator)`, `tabTo(page, target, limit = 40)`, `expectNoAxeViolations(page)`;
  - the npm script `e2e:journey` and the CI job `web-journey`.

- [ ] **Step 1: Add the dependency and the script**

Replace `web/package.json` with:

```json
{
  "name": "comply-web",
  "version": "0.0.0",
  "private": true,
  "packageManager": "npm@11.17.0",
  "scripts": {
    "ng": "ng",
    "start": "ng serve",
    "build": "ng build",
    "test": "ng test --watch=false",
    "lint": "ng lint",
    "lint:rules": "node scripts/check-lint-rules.mjs",
    "api:generate": "openapi-ts -f openapi-ts.config.mjs",
    "api:check": "node scripts/check-api.mjs",
    "e2e:image": "docker build -t comply-web:e2e .",
    "e2e": "playwright test",
    "e2e:journey": "playwright test -c playwright.journey.config.ts"
  },
  "dependencies": {
    "@angular/cdk": "22.3.2",
    "@angular/common": "22.3.2",
    "@angular/compiler": "22.3.2",
    "@angular/core": "22.3.2",
    "@angular/forms": "22.3.2",
    "@angular/material": "22.3.2",
    "@angular/platform-browser": "22.3.2",
    "@angular/router": "22.3.2",
    "firebase": "13.4.0",
    "rxjs": "7.8.2",
    "tslib": "2.9.1"
  },
  "devDependencies": {
    "@angular/build": "22.3.0",
    "@angular/cli": "22.3.0",
    "@angular/compiler-cli": "22.3.2",
    "@axe-core/playwright": "4.14.1",
    "@eslint/js": "10.0.1",
    "@hey-api/openapi-ts": "0.99.0",
    "@playwright/test": "1.65.2",
    "angular-eslint": "22.8.0",
    "eslint": "10.16.0",
    "jsdom": "31.0.1",
    "prettier": "3.10.2",
    "typescript": "6.0.3",
    "typescript-eslint": "8.74.0",
    "vitest": "5.1.2"
  }
}
```

Run: `npm --prefix web install` (sandbox off).
Then check `git diff --stat web/package-lock.json` and `git diff web/package-lock.json`: the only added entries are `node_modules/@axe-core/playwright` 4.14.1 (integrity `sha512-cSN1ijrWLnlOof22sPN4RtWGSoPpt7GzOVyOKomyhnPsy1fPNoRdBiJAUziuCRs8KoK50kKufiMUFt7itAuwOg==`, license `MPL-2.0`, dependency `axe-core: ~4.14.1`) and `node_modules/axe-core` 4.14.1 (license `MPL-2.0`), plus the `devDependencies` line in the root entry. If anything else changes, stop and report it.

- [ ] **Step 2: Expose the identity fakes on their own**

Replace `web/e2e/fakes.ts` with:

```typescript
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import type { Page, Route } from '@playwright/test';

export const API = 'http://localhost:9';
export const TENANT = 'operators-e2e';

/** An unsigned JWT-shaped string built at run time; Firebase only decodes it, the mocked API never checks it. */
export function fakeIdToken(generation: number): string {
  const now = Math.floor(Date.now() / 1000);
  const encode = (value: object) => Buffer.from(JSON.stringify(value)).toString('base64url');
  return [
    encode({ alg: 'none', typ: 'JWT' }),
    encode({ sub: 'operator-1', iat: now, exp: now + 3600, firebase: { tenant: TENANT }, generation }),
    'unsigned',
  ].join('.');
}

type Json = Record<string, unknown>;

interface FakeProposal {
  proposalId: string;
  unitLocator: string;
  status: string;
  proposal: Json & { confidence: { predicate: string; citation: string } };
  findings: Json[];
  citedUnits: Json[];
  history: Json[];
  modelId: string | null;
  promptVersion: string | null;
  stagedAt: string;
}

interface FakeDraft {
  draft: Json & { draftId: string; state: string; version: number; createdAt: string };
  latestValidation: Json | null;
  history: Json[];
  proposals: FakeProposal[];
}

/** The review fixture: real normalizer units (golden files) and proposals valid against rule-proposal/1. */
function loadCatalog(): FakeDraft[] {
  const text = readFileSync(join(__dirname, 'fixtures', 'review-catalog.json'), 'utf8');
  return (JSON.parse(text) as { drafts: FakeDraft[] }).drafts;
}

export interface FakeOptions {
  /** Serve the drafts and proposals in e2e/fixtures/review-catalog.json; without it there are no drafts. */
  readonly catalog?: boolean;
  /** Roles /v1/me returns. */
  readonly roles?: string[];
  /** Another reviewer accepts this proposal just before the operator's command, which then fails with 409. */
  readonly concurrentUpdateOn?: string;
  /** The proposal endpoints answer 404 FEATURE_DISABLED. */
  readonly proposalsDisabled?: boolean;
  /** Commands wait until releaseCommands() is called. */
  readonly holdCommands?: boolean;
}

export interface Fakes {
  /** The Authorization header of every API call, in order. */
  readonly apiAuthorizations: string[];
  /** The Authorization header of every /v1/me call, in order. */
  readonly meAuthorizations: string[];
  /** Every command sent: method, path and body. */
  readonly commands: { path: string; body: unknown }[];
  readonly refreshCount: () => number;
  readonly releaseCommands: () => void;
}

/**
 * Mocks Identity Toolkit and Secure Token only: sign-in for the operator tenant returns an unsigned token, and each
 * refresh returns a new one. The review journey uses this with the real API; installFakes adds a mocked API.
 */
export async function installIdentityFakes(page: Page): Promise<{ readonly refreshCount: () => number }> {
  let refreshes = 0;
  await page.route('https://identitytoolkit.googleapis.com/**', async (route: Route) => {
    const url = new URL(route.request().url());
    if (url.pathname.endsWith('/accounts:signInWithPassword')) {
      const body = route.request().postDataJSON() as { email: string; tenantId?: string };
      if (body.tenantId !== TENANT) {
        return route.fulfill({ status: 400, json: { error: { code: 400, message: 'TENANT_ID_MISMATCH' } } });
      }
      return route.fulfill({
        json: {
          kind: 'identitytoolkit#VerifyPasswordResponse',
          localId: 'operator-1',
          email: body.email,
          idToken: fakeIdToken(0),
          refreshToken: 'fake-refresh-token',
          expiresIn: '3600',
          registered: true,
        },
      });
    }
    if (url.pathname.endsWith('/accounts:lookup')) {
      return route.fulfill({
        json: { users: [{ localId: 'operator-1', email: 'operator@example.test', tenantId: TENANT, lastLoginAt: '1' }] },
      });
    }
    return route.fulfill({ status: 404, json: { error: { code: 404, message: 'NOT_MOCKED' } } });
  });

  await page.route('https://securetoken.googleapis.com/**', async (route: Route) => {
    refreshes += 1;
    return route.fulfill({
      json: {
        access_token: fakeIdToken(refreshes),
        id_token: fakeIdToken(refreshes),
        expires_in: '3600',
        token_type: 'Bearer',
        refresh_token: 'fake-refresh-token',
        user_id: 'operator-1',
      },
    });
  });
  return { refreshCount: () => refreshes };
}

/**
 * Mocks Identity Toolkit, Secure Token and the API. meStatuses lists the status /v1/me returns per call (the last
 * one repeats); a 200 returns the operator.
 */
export async function installFakes(page: Page, meStatuses: number[] = [200], options: FakeOptions = {}): Promise<Fakes> {
  const apiAuthorizations: string[] = [];
  const meAuthorizations: string[] = [];
  const commands: { path: string; body: unknown }[] = [];
  const drafts = options.catalog === true ? loadCatalog() : [];
  let release: () => void = () => undefined;
  const held = new Promise<void>((resolve) => (release = resolve));
  let meCalls = 0;

  const identity = await installIdentityFakes(page);

  await page.route(`${API}/**`, async (route: Route) => {
    const request = route.request();
    const cors = {
      'Access-Control-Allow-Origin': new URL(page.url() || 'http://localhost:8081').origin,
      'Access-Control-Allow-Headers': 'Authorization, Content-Type',
      'Access-Control-Allow-Methods': 'GET, POST',
    };
    if (request.method() === 'OPTIONS') {
      return route.fulfill({ status: 204, headers: cors });
    }
    const authorization = request.headers()['authorization'] ?? '';
    apiAuthorizations.push(authorization);
    const url = new URL(request.url());
    const problem = (status: number, code?: string) =>
      route.fulfill({
        status,
        headers: { ...cors, 'Content-Type': 'application/problem+json' },
        body: JSON.stringify({ type: 'about:blank', title: 'Refused', status, ...(code ? { code } : {}) }),
      });
    if (url.pathname === '/v1/me') {
      meAuthorizations.push(authorization);
      const status = meStatuses[Math.min(meCalls, meStatuses.length - 1)];
      meCalls += 1;
      if (status === 200) {
        return route.fulfill({
          headers: cors,
          json: {
            tenantId: 'tenant-1',
            subjectRef: 'operator-1',
            roles: options.roles ?? ['CATALOG_REVIEWER'],
            tenantStatus: 'ACTIVE',
          },
        });
      }
      return problem(status);
    }

    const match = /^\/v1\/admin\/catalog-drafts(?:\/([^/]+)(?:\/ai-proposals(?:\/([^/]+)(?:\/(accept|reject))?)?)?)?$/.exec(
      url.pathname,
    );
    if (match === null) {
      return problem(404);
    }
    const [, draftId, proposalId, command] = match;
    const isProposalPath = url.pathname.includes('/ai-proposals');
    if (draftId === undefined) {
      return route.fulfill({ headers: cors, json: { items: drafts.map(summary), nextCursor: null } });
    }
    const draft = drafts.find((candidate) => candidate.draft.draftId === draftId);
    if (draft === undefined) {
      return problem(404, 'DRAFT_NOT_FOUND');
    }
    if (!isProposalPath) {
      return route.fulfill({
        headers: cors,
        json: { draft: summary(draft), latestValidation: draft.latestValidation, history: draft.history },
      });
    }
    if (options.proposalsDisabled === true) {
      return problem(404, 'FEATURE_DISABLED');
    }
    if (proposalId === undefined) {
      const status = url.searchParams.get('status');
      const limit = Number(url.searchParams.get('limit') ?? '50');
      const items = draft.proposals
        .filter((candidate) => status === null || candidate.status === status)
        .sort((a, b) => a.unitLocator.localeCompare(b.unitLocator) || a.proposalId.localeCompare(b.proposalId))
        .slice(0, limit)
        .map((candidate) => ({
          proposalId: candidate.proposalId,
          unitLocator: candidate.unitLocator,
          status: candidate.status,
          confidence: candidate.proposal.confidence,
          findingCount: candidate.findings.length,
          stagedAt: candidate.stagedAt,
        }));
      return route.fulfill({ headers: cors, json: { draftId, items, nextCursor: null } });
    }
    const proposal = draft.proposals.find((candidate) => candidate.proposalId === proposalId);
    if (proposal === undefined) {
      return problem(404, 'PROPOSAL_NOT_FOUND');
    }
    if (command === undefined) {
      return route.fulfill({ headers: cors, json: { ...proposal, draftId } });
    }

    const body: unknown = request.postDataJSON();
    commands.push({ path: url.pathname, body });
    if (options.holdCommands === true) {
      await held;
    }
    if (options.concurrentUpdateOn === proposalId) {
      decide(draft, proposal, 'ACCEPTED', 'reviewer-2', null);
      return problem(409, 'CONCURRENT_UPDATE');
    }
    const allowed = command === 'accept' ? ['AI_PROPOSED'] : ['AI_PROPOSED', 'VERIFIER_FAILED'];
    if (draft.draft.state !== 'DRAFT_AI_PROPOSED' || !allowed.includes(proposal.status)) {
      return problem(409, 'ILLEGAL_TRANSITION');
    }
    const status = command === 'accept' ? 'ACCEPTED' : 'REJECTED';
    const reason = command === 'reject' ? String((body as { reason?: unknown }).reason) : null;
    decide(draft, proposal, status, 'operator-1', reason);
    return route.fulfill({ headers: cors, json: { proposalId, status } });
  });

  return {
    apiAuthorizations,
    meAuthorizations,
    commands,
    refreshCount: identity.refreshCount,
    releaseCommands: () => release(),
  };
}

function summary(draft: FakeDraft): Json {
  const count = (status: string) => draft.proposals.filter((proposal) => proposal.status === status).length;
  return {
    ...draft.draft,
    proposalCounts: {
      aiProposed: count('AI_PROPOSED'),
      verifierFailed: count('VERIFIER_FAILED'),
      accepted: count('ACCEPTED'),
      rejected: count('REJECTED'),
    },
  };
}

function decide(draft: FakeDraft, proposal: FakeProposal, status: string, subjectRef: string, reason: string | null) {
  proposal.status = status;
  proposal.history.push({
    action: status === 'ACCEPTED' ? 'ACCEPT_PROPOSAL' : 'REJECT_PROPOSAL',
    outcome: 'SUCCEEDED',
    role: 'CATALOG_REVIEWER',
    subjectRef,
    reason,
    findings: [],
    decidedAt: new Date().toISOString(),
  });
  draft.draft.version += 1;
}

/** Records CSP violations the page reports. */
export async function watchCspViolations(page: Page): Promise<string[]> {
  const violations: string[] = [];
  await page.exposeFunction('reportCspViolation', (detail: string) => violations.push(detail));
  await page.addInitScript(() => {
    document.addEventListener('securitypolicyviolation', (event) => {
      (window as unknown as { reportCspViolation(detail: string): void }).reportCspViolation(
        `${event.violatedDirective} ${event.blockedURI}`,
      );
    });
  });
  page.on('console', (message) => {
    if (message.text().includes('Content Security Policy')) {
      violations.push(message.text());
    }
  });
  return violations;
}

/** Signs in from the given path; the sign-in page returns the operator there. */
export async function signIn(page: Page, path = '/'): Promise<void> {
  await page.goto(path);
  await page.getByLabel('Email').fill('operator@example.test');
  await page.getByLabel('Password').fill('not-a-real-password');
  await page.getByRole('button', { name: 'Sign in' }).click();
}
```

This is a refactor: `installFakes` keeps its signature and results, and no assertion changes. Run `npm --prefix web run e2e` (image from Task 4). Expected: 18 passed.

- [ ] **Step 3: Write the journey**

Create `web/e2e-journey/journey.ts`:

```typescript
import AxeBuilder from '@axe-core/playwright';
import { type Browser, expect, type Locator, type Page } from '@playwright/test';
import { installIdentityFakes, signIn } from '../e2e/fakes';

/** The API ReviewJourneyServer runs (platform/comply-api test sources); the web image is told this origin. */
export const API_ORIGIN = 'http://localhost:8092';
/** Node calls 127.0.0.1 directly: the servers bind only there, and Node may resolve localhost to ::1 first. */
const API = 'http://127.0.0.1:8092';
const SEEDS = 'http://127.0.0.1:8093';
/** The operator tenant ApiTestDatabase seeds; the API's test profile accepts test:<tenant>:<subject>:<roles>. */
const OPERATOR_TENANT = '0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a';

export interface Operator {
  readonly subject: string;
  readonly roles: readonly string[];
}

export const REVIEWER: Operator = { subject: 'reviewer-1', roles: ['CATALOG_REVIEWER', 'CATALOG_PUBLISHER'] };
export const SECOND_REVIEWER: Operator = { subject: 'reviewer-2', roles: ['CATALOG_REVIEWER'] };
export const PUBLISHER: Operator = { subject: 'publisher-1', roles: ['CATALOG_PUBLISHER'] };

function bearer(operator: Operator): string {
  return `Bearer test:${OPERATOR_TENANT}:${operator.subject}:${operator.roles.join(',')}`;
}

export interface Seeded {
  readonly draftId: string;
  readonly proposalId: string;
}

/** A fresh NIST draft with one AI proposal awaiting review, staged by the API's own run with a scripted model. */
export async function seedDraft(): Promise<Seeded> {
  const response = await fetch(`${SEEDS}/drafts`, { method: 'POST' });
  expect(response.status).toBe(200);
  return (await response.json()) as Seeded;
}

/** What another operator does meanwhile, sent straight to the API. Returns the status and the problem code, if any. */
export async function command(
  operator: Operator,
  path: string,
  body?: object,
): Promise<{ status: number; code: string | undefined }> {
  const response = await fetch(`${API}/v1/admin/catalog-drafts/${path}`, {
    method: 'POST',
    headers: { Authorization: bearer(operator), 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const json = (await response.json()) as { code?: string };
  return { status: response.status, code: json.code };
}

/**
 * Opens a fresh browser context signed in as this operator at path. Google sign-in is mocked; every API call goes to
 * the real API with the operator's test bearer in place of the mocked Firebase token. The browser makes its own CORS
 * preflight, so the API's COMPLY_WEB_ORIGINS check is exercised for real.
 */
export async function openAs(browser: Browser, operator: Operator, path: string): Promise<Page> {
  const context = await browser.newContext();
  const page = await context.newPage();
  await installIdentityFakes(page);
  await operatorRoute(page, operator);
  await signIn(page, path);
  return page;
}

/** Sends every API call from this page with the operator's test bearer in place of the mocked Firebase token. */
export async function operatorRoute(page: Page, operator: Operator): Promise<void> {
  await page.route(`${API_ORIGIN}/**`, (route) =>
    route.continue({ headers: { ...route.request().headers(), authorization: bearer(operator) } }),
  );
}

/** Presses Tab until target has focus: proves it is reachable by keyboard alone, in tab order, within a bound. */
export async function tabTo(page: Page, target: Locator, limit = 40): Promise<void> {
  for (let presses = 0; presses < limit; presses += 1) {
    if (await target.evaluate((element) => element === document.activeElement)) {
      return;
    }
    await page.keyboard.press('Tab');
  }
  await expect(target, `not reached within ${limit} Tab presses`).toBeFocused();
}

/** WCAG 2.0, 2.1 and 2.2 A and AA rules over the whole page, as it is now. */
export async function expectNoAxeViolations(page: Page): Promise<void> {
  const results = await new AxeBuilder({ page })
    .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
    .analyze();
  expect(results.violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(', ')}`)).toEqual([]);
}
```

Create `web/e2e-journey/journey.spec.ts`:

```typescript
import { expect, test } from '@playwright/test';
import { installIdentityFakes, signIn } from '../e2e/fakes';
import {
  PUBLISHER,
  REVIEWER,
  SECOND_REVIEWER,
  command,
  expectNoAxeViolations,
  operatorRoute,
  openAs,
  seedDraft,
  tabTo,
} from './journey';

// The real API (ReviewJourneyServer) on Testcontainers, with fixture proposals from a scripted model: no Vertex call.
// Each test seeds its own draft, so the tests do not depend on each other or on their order.

test('RGWUX04 RGWUX05 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations', async ({
  browser,
}) => {
  const { draftId, proposalId } = await seedDraft();
  const reviewer = await openAs(browser, REVIEWER, `/drafts/${draftId}`);
  await expect(reviewer.getByRole('heading', { name: 'Draft of nist-sp-800-53-r5' })).toBeVisible();
  await expectNoAxeViolations(reviewer);

  await tabTo(reviewer, reviewer.getByRole('link', { name: 'Awaiting review: 1' }));
  await reviewer.keyboard.press('Enter');
  const rows = reviewer.getByRole('table', { name: 'Proposals' }).getByRole('link');
  await expect(rows).toHaveText(['nist:ac-1']);
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, rows.nth(0));
  await reviewer.keyboard.press('Enter');

  await expect(reviewer).toHaveURL(`/drafts/${draftId}/proposals/${proposalId}`);
  await expect(reviewer.getByRole('heading', { name: 'Review proposal' })).toBeVisible();
  // The link that was pressed is gone with its page; focus moves to main, so Tab continues in the new page.
  await expect(reviewer.locator('main')).toBeFocused();
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Show source text' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByRole('button', { name: 'Hide source text' })).toHaveAttribute('aria-expanded', 'true');
  await expectNoAxeViolations(reviewer);
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Accept proposal' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByText('Proposal accepted.')).toBeVisible();
  await expect(reviewer.getByText('All proposals in this draft are decided.')).toBeVisible();
  await tabTo(reviewer, reviewer.getByRole('link', { name: 'Back to the draft' }));
  await reviewer.keyboard.press('Enter');

  await expect(reviewer.getByRole('heading', { name: 'Draft of nist-sp-800-53-r5' })).toBeVisible();
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Validate draft' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByText('Draft validated.')).toBeVisible();
  await expect(reviewer.locator('.result')).toBeFocused();
  await tabTo(reviewer, reviewer.getByRole('button', { name: 'Approve draft' }));
  await reviewer.keyboard.press('Enter');
  await expect(reviewer.getByText('Draft approved.')).toBeVisible();
  // The approver holds the publisher role too, and is still not offered publish (separation of duties).
  await expect(reviewer.getByText('You approved this draft. A different operator must publish it.')).toBeVisible();
  await expect(reviewer.getByRole('button', { name: 'Publish draft…' })).toHaveCount(0);
  await expectNoAxeViolations(reviewer);

  const publisher = await openAs(browser, PUBLISHER, `/drafts/${draftId}`);
  await expect(publisher.getByText('Approved', { exact: true })).toBeVisible();
  const publish = publisher.getByRole('button', { name: 'Publish draft…' });
  await tabTo(publisher, publish);
  await publisher.keyboard.press('Enter');
  const dialog = publisher.getByRole('alertdialog', { name: 'Publish the draft of nist-sp-800-53-r5?' });
  await expect(dialog).toContainText('Publishing cannot be undone.');
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await expectNoAxeViolations(publisher);
  // Escape cancels, sends nothing and returns focus to the button that opened the dialog.
  await publisher.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);
  await expect(publish).toBeFocused();
  await expect(publisher.getByText('Approved', { exact: true })).toBeVisible();

  await publisher.keyboard.press('Enter');
  await expect(dialog.getByRole('button', { name: 'Cancel' })).toBeFocused();
  await publisher.keyboard.press('Tab');
  await expect(dialog.getByRole('button', { name: 'Publish draft' })).toBeFocused();
  await publisher.keyboard.press('Enter');
  await expect(publisher.getByText('Draft published.')).toBeVisible();
  await expect(publisher.getByText('Published', { exact: true })).toBeVisible();
  await expect(publisher.getByText('This draft is closed; no command applies to it.')).toBeVisible();
  await expect(publisher.getByRole('table', { name: 'Decision history' })).toContainText('publisher-1');
  await expectNoAxeViolations(publisher);
});

test('RGWUX04 a proposal another reviewer decided meanwhile reloads and names its state', async ({ browser }) => {
  const { draftId, proposalId } = await seedDraft();
  const page = await openAs(browser, REVIEWER, `/drafts/${draftId}/proposals/${proposalId}`);
  await page.getByRole('button', { name: 'Show source text' }).click();
  expect(await command(SECOND_REVIEWER, `${draftId}/ai-proposals/${proposalId}/accept`)).toEqual({
    status: 200,
    code: undefined,
  });

  await page.getByRole('button', { name: 'Accept proposal' }).click();
  await expect(page.getByText('This item changed since you opened it. It is now Accepted (draft: AI proposed).')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('table', { name: 'Proposal decision history' })).toContainText('reviewer-2');
});

test('RGWUX04 a draft another operator changed meanwhile reloads and names its state', async ({ browser }) => {
  const { draftId, proposalId } = await seedDraft();
  await command(SECOND_REVIEWER, `${draftId}/ai-proposals/${proposalId}/accept`);
  await command(SECOND_REVIEWER, `${draftId}/validate`);
  await command(SECOND_REVIEWER, `${draftId}/approve`);
  const page = await openAs(browser, PUBLISHER, `/drafts/${draftId}`);
  await expect(page.getByRole('button', { name: 'Publish draft…' })).toBeVisible();
  expect(await command(SECOND_REVIEWER, `${draftId}/reject`, { reason: 'SOURCE_DEFECT' })).toEqual({
    status: 200,
    code: undefined,
  });

  await page.getByRole('button', { name: 'Publish draft…' }).click();
  await page.getByRole('alertdialog').getByRole('button', { name: 'Publish draft' }).click();
  await expect(page.getByText('This item changed since you opened it. It is now Rejected.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish draft…' })).toHaveCount(0);
  await expect(page.getByText('This draft is closed; no command applies to it.')).toBeVisible();
});

test('RGWUX04 the approver cannot publish: the page says why and the API refuses it', async ({ browser }) => {
  const { draftId, proposalId } = await seedDraft();
  await command(SECOND_REVIEWER, `${draftId}/ai-proposals/${proposalId}/accept`);
  await command(SECOND_REVIEWER, `${draftId}/validate`);
  const page = await openAs(browser, REVIEWER, `/drafts/${draftId}`);
  await page.getByRole('button', { name: 'Approve draft' }).click();
  await expect(page.getByText('Draft approved.')).toBeVisible();
  await expect(page.getByText('You approved this draft. A different operator must publish it.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Publish draft…' })).toHaveCount(0);

  expect(await command(REVIEWER, `${draftId}/publish`)).toEqual({ status: 403, code: 'SEPARATION_OF_DUTIES' });
});

test('RGWUX04 RGWUX05 a reviewer rejects a draft by keyboard after a confirmation that names the reason', async ({
  browser,
}) => {
  const { draftId } = await seedDraft();
  const page = await openAs(browser, REVIEWER, `/drafts/${draftId}`);
  const reject = page.getByRole('button', { name: 'Reject draft…' });
  await expect(reject).toBeDisabled();
  const reason = page.getByRole('radio', { name: 'The source document is defective' });
  await tabTo(page, reason);
  await page.keyboard.press('Space');
  await expect(reason).toBeChecked();
  await tabTo(page, reject);
  await page.keyboard.press('Enter');

  const dialog = page.getByRole('alertdialog', { name: 'Reject the draft of nist-sp-800-53-r5?' });
  await expect(dialog).toContainText('The draft closes with the reason "The source document is defective" and can never be published.');
  await expectNoAxeViolations(page);
  await page.keyboard.press('Tab');
  await expect(dialog.getByRole('button', { name: 'Reject draft' })).toBeFocused();
  await page.keyboard.press('Enter');
  await expect(page.getByText('Draft rejected.')).toBeVisible();
  await expect(page.getByText('Rejected', { exact: true })).toBeVisible();
  await expectNoAxeViolations(page);
});

test('RGWUX05 the sign-in page and the drafts list have no axe violations', async ({ page }) => {
  await seedDraft();
  await installIdentityFakes(page);
  await operatorRoute(page, REVIEWER);
  await page.goto('/');
  await expect(page.getByRole('button', { name: 'Sign in' })).toBeVisible();
  await expectNoAxeViolations(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  await expect(page.getByRole('link', { name: 'nist-sp-800-53-r5' }).first()).toBeVisible();
  await expectNoAxeViolations(page);
});
```

Create `web/playwright.journey.config.ts`:

```typescript
import { defineConfig, devices } from '@playwright/test';

// The review journey against the real API (npm run e2e:journey). Start the API first, from the repository root:
//   ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -Pcomply-journey test-compile -DskipTests
// It serves the API on 127.0.0.1:8092 and seeds on 127.0.0.1:8093 (ReviewJourneyServer). Google sign-in is mocked in
// each test; the API is not.
const PORT = 8082;

export default defineConfig({
  testDir: './e2e-journey',
  forbidOnly: !!process.env['CI'],
  retries: 0,
  workers: 1,
  timeout: 60_000,
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never', outputFolder: 'playwright-report-journey' }]] : 'list',
  outputDir: 'test-results-journey',
  use: { baseURL: `http://localhost:${PORT}`, trace: 'retain-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: [
    {
      // Only checks the API is up; it is started outside Playwright because Maven owns its classpath.
      command: 'node -e "process.exit(1)"',
      url: 'http://127.0.0.1:8093/health',
      reuseExistingServer: true,
      timeout: 5_000,
    },
    {
      command:
        `docker run --rm --name comply-web-journey -p ${PORT}:8080` +
        ' -e COMPLY_API_ORIGIN=http://localhost:8092' +
        ' -e COMPLY_FIREBASE_API_KEY=fake-api-key' +
        ' -e COMPLY_OPERATOR_TENANT_ID=operators-e2e' +
        ' comply-web:e2e',
      url: `http://localhost:${PORT}/config.json`,
      reuseExistingServer: false,
      timeout: 60_000,
      gracefulShutdown: { signal: 'SIGTERM', timeout: 10_000 },
    },
  ],
});
```

Replace `web/.gitignore` with these seven lines:

```
node_modules
dist
.angular
test-results
playwright-report
test-results-journey
playwright-report-journey
```

- [ ] **Step 4: Run the journey**

1. Start the Journey API command in the background and wait for `/health`.
2. `npm --prefix web run e2e:image`, then `npm --prefix web run e2e:journey`.

Expected: 6 passed:
- `RGWUX04 RGWUX05 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations`
- `RGWUX04 a proposal another reviewer decided meanwhile reloads and names its state`
- `RGWUX04 a draft another operator changed meanwhile reloads and names its state`
- `RGWUX04 the approver cannot publish: the page says why and the API refuses it`
- `RGWUX04 RGWUX05 a reviewer rejects a draft by keyboard after a confirmation that names the reason`
- `RGWUX05 the sign-in page and the drafts list have no axe violations`

- [ ] **Step 5: Prove the axe scan fails on a real violation, then restore**

1. In `web/src/app/features/drafts/drafts.scss`, delete the `.counts a { … }` rule and the comment line above it.
2. `npm --prefix web run e2e:image`, then `npm --prefix web run e2e:journey -- -g "keyboard alone"`. Expected: FAIL in `expectNoAxeViolations` with a `target-size` violation on the count links.
3. Put the rule and its comment back exactly as they were, and check that `git diff --exit-code web/src/app/features/drafts/drafts.scss` prints nothing (the file is as committed in Task 3). Rebuild the image and run the same test. Expected: 1 passed.

Record the failing violation line in the task report.

- [ ] **Step 6: Document the script**

In `web/README.md`, add this row to the scripts table directly after the `run e2e:image` / `run e2e` row:

```markdown
| `run e2e:journey` | Run the review journey against the real API, with Google sign-in mocked and an axe scan of each screen. Build the image first, and start the API from the repository root with `./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -Pcomply-journey test-compile -DskipTests` (needs Docker; serves 127.0.0.1:8092 and seeds on 127.0.0.1:8093) |
```

- [ ] **Step 7: Append the CI job**

Append this to the end of `.github/workflows/ci.yml`, after the current last line (215, the `if-no-files-found: ignore` of the `web` job), with one blank line before it:

```yaml
  web-journey:
    # implements: RGW-UX-04, RGW-UX-05
    # The review journey against the real API: ReviewJourneyServer (comply-journey profile) runs the API on Testcontainers
    # with a scripted model, so no Vertex call; Playwright drives the locally built nginx image with only Google sign-in
    # mocked, and scans each screen with axe. Everything binds to localhost and nothing is pushed (RGW-5).
    runs-on: ubuntu-latest
    permissions:
      contents: read
    steps:
      - uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
          cache: maven

      - name: Set up Node
        uses: actions/setup-node@v4
        with:
          node-version-file: web/.nvmrc
          cache: npm
          cache-dependency-path: web/package-lock.json

      - name: Start the journey API
        run: |
          nohup ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -Pcomply-journey test-compile -DskipTests \
            > journey-server.log 2>&1 &
          for attempt in $(seq 1 300); do
            if curl -fsS http://127.0.0.1:8093/health > /dev/null; then
              exit 0
            fi
            sleep 2
          done
          tail -200 journey-server.log
          exit 1

      - name: Install
        working-directory: web
        run: npm ci

      - name: Build the image
        working-directory: web
        run: npm run e2e:image

      - name: Install Chromium
        working-directory: web
        run: npx playwright install --with-deps chromium

      - name: Playwright journey
        working-directory: web
        run: npm run e2e:journey

      - name: Upload the journey report and API log
        if: failure()
        uses: actions/upload-artifact@v4
        with:
          name: playwright-report-journey
          path: |
            web/playwright-report-journey
            journey-server.log
          if-no-files-found: ignore
```

Check:
- `git diff .github/workflows/ci.yml` shows only added lines, after line 215.
- The file parses, and the jobs are the old ones plus `web-journey`: `node -e "const y=require('/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/web/node_modules/js-yaml');console.log(Object.keys(y.load(require('fs').readFileSync('/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/.github/workflows/ci.yml','utf8')).jobs).join(' '))"`. Record the printed job list.

- [ ] **Step 8: Run the other web checks, then stop the API**

Run: `npm --prefix web run lint`, then `npm --prefix web test`.
Expected: lint is clean; 78 tests in 19 files pass.
Stop the journey API and check that `pgrep -fl Pcomply-journey` prints nothing.

- [ ] **Step 9: Commit**

```bash
git add web/package.json
git add web/package-lock.json
git add web/e2e/fakes.ts
git add web/e2e-journey/journey.ts
git add web/e2e-journey/journey.spec.ts
git add web/playwright.journey.config.ts
git add web/.gitignore
git add web/README.md
git add .github/workflows/ci.yml
git commit -m "Run the review journey against the real API with an axe scan of each screen, locally and in CI"
```

---

### Task 7: Evidence and the gate build

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (section A.24, rows RGW-UX-04 and RGW-UX-05)
- Modify: `platform/README.md` (the Rule Governance Workbench `Planned` row)
- Create: `docs/superpowers/evidence/RGW-4-gate.md`

**Interfaces:**
- Consumes:
  - the commits of Tasks 1–6, plus the final-review fix commit if there is one;
  - the task reports: the build size table (Task 3), the RED titles and the PROC-04 list (Task 4), the server checks (Task 5), the lock diff, the axe failure proof and the CI job list (Task 6).
- Produces: the evidence record for PROC-08.

- [ ] **Step 1: Run every web check from a clean install**

Run, in order, from the worktree root (npm, Docker and the journey API with the sandbox off):
1. `npm --prefix web ci`
2. `npm --prefix web run api:check`
3. `npm --prefix web run lint`
4. `npm --prefix web run lint:rules`
5. `npm --prefix web test`
6. `npm --prefix web run build`
7. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
8. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`
9. Start the Journey API in the background, wait for `/health`, then `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:journey`. Stop the API afterwards.

Expected: all pass, with 78 unit tests in 19 files, 18 fake Playwright tests, 6 journey tests, and an initial bundle near 616 kB. Record each result line.

- [ ] **Step 2: Mark the RGW-4 rows implemented**

In section A.24, change the status of `RGW-UX-04` and `RGW-UX-05` from `PLANNED` to `IMPLEMENTED`. Nothing else changes.

In `platform/README.md`, replace this row:

```markdown
| Rule Governance Workbench: publication journey, accessibility scan, deployment | Planned | phase:RGW-4, phase:RGW-5 | - |
```

with these two rows:

```markdown
| Rule Governance Workbench publication: draft validate, approve, reject and publish, confirmation, accessibility scan, real-API journey | Implemented | phase:RGW-4 | RGW-4-gate.md |
| Rule Governance Workbench: deployment | Planned | phase:RGW-5 | - |
```

- [ ] **Step 3: Security pass**

Spec §8 asks for a security check before each gate. Check each item and record the result (pass, or the finding) in the evidence:

- **Untrusted text.**
  - `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing.
  - `lint:rules` passes.
  - Validation finding codes and dialog text are shown by interpolation; the dialog's title names the source ID from the server as text.
- **No external links.** `grep -rn 'http' web/src/app/features web/src/app/shared` finds no URL in a template. Every new link uses `routerLink`.
- **Commands.**
  - Validate, approve and publish send no body; draft reject sends only `{reason}` (unit tests `RGWUX04 sends validate, approve and publish with no body and draft reject with only the reason` and `RGWUX04 rejects with only the reason and approves with no body`).
  - Commands use the draft ID from the server's response, not from the URL.
  - One command at a time (`RGWUX04 sends one command at a time`). No command is retried by the app; the RGW-3 note on the interceptor's single retry after a 401 still applies.
  - Publish and draft reject need a confirming click on the dialog's second button; Enter or Escape on open does not confirm (journey test 1).
- **Separation of duties.** The client hides publish from the approver, and the server still refuses it: the journey's direct `POST …/publish` by the approver gets `403 SEPARATION_OF_DUTIES`.
- **Session and token handling.** Unchanged from RGW-3: `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment in `firebase-identity-client.ts`.
- **CSP.** No `'unsafe-inline'` or `'unsafe-eval'` was added (`grep -rn "unsafe-" web/nginx web/src` shows the same two lines as at RGW-3: the nginx comment and the `app-config.spec.ts` fixture). The dialog adds no inline style the CSP refuses: the journey ran under the served CSP.
- **Journey API.** `ReviewJourneyServer` is in test sources only, binds to 127.0.0.1 only (Task 5 `lsof`), runs only with `-Pcomply-journey`, and allows only the origin `http://localhost:8082` (Task 5 preflight checks). The test bearers it accepts exist only under the `test` profile.
- **CI job.** `permissions: contents: read`, no secrets, no push, no deploy step; actions pinned to the same major versions as the existing jobs.
- **Dependencies.** `git diff e061b43 -- web/package.json` (the RGW-3 approval commit) shows only the `e2e:journey` script and the `@axe-core/playwright` line, and `git diff e061b43 -- web/package-lock.json` only the two packages (Task 6). Run `npm --prefix web audit` and `npm --prefix web audit --omit=dev` (sandbox off), and record both totals. The `--omit=dev` total should equal RGW-3's; any new finding in either: stop and report.
- **Secrets.** Scan the committed tree with gitleaks. A worktree's `.git` is a file, so export the tree first:
  - `mkdir -p /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw4-scan`
  - `git archive --format=tar -o /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw4-scan/tree.tar HEAD web .github platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/ReviewJourneyServer.java platform/comply-api/pom.xml .gitleaks.toml`
  - `tar -xf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw4-scan/tree.tar -C /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw4-scan`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock docker run --rm -v /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw4-scan:/repo -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 dir . --config /repo/.gitleaks.toml --redact --exit-code 1` (sandbox off)

  Expected: `no leaks found`. If it finds anything, stop and report it by path:line. Never add an allowlist entry.

- [ ] **Step 4: Accessibility pass**

Record a table of item and result:
- **axe:** each `expectNoAxeViolations` call in the journey passed with zero violations; list the screens scanned (D8) and the count of scans. Include the Task 6 proof that a `target-size` violation fails the test.
- **Keyboard alone:** journey test 1 goes from the draft page through the queue, the workbench, back to the draft, validate, approve and publish (with the dialog) with `Tab`, `Enter` and `Escape` only; test 5 rejects a draft with `Tab`, `Space` and `Enter`.
- **Focus:** after each command focus is on `.result`; after a link that leaves its page focus is on `main`; after "Next proposal to review" focus is on the heading; the dialog opens on Cancel and returns focus to its opener.
- **Shortcuts:** `j`/`k` act only on a focused row (WCAG 2.1.4); there is no single-key command.
- **Disabled controls:** Accept is focusable with `aria-disabled` and its hint; "Reject draft…" is disabled until a reason is chosen.
- **Manual items, as at RGW-3:** every table has a caption and `scope="col"` headers; the reason groups have a legend; errors use `role="alert"`; no stylesheet sets `outline: none`; the `templateAccessibility` lint rules are clean.
- **Not covered:** a screen-reader run and a contrast check by hand. Say so.

- [ ] **Step 5: Write the evidence**

Write `docs/superpowers/evidence/RGW-4-gate.md` with the sections listed after Step 6, with the gate build section left as "pending". The P rows need an evidence record that cites them before the gate build runs.

- [ ] **Step 6: Run the gate build, then fill in its section**

Check that no other Maven build and no journey API is running, then run the Java gate command.

Expected: BUILD SUCCESS. Every row due at RGW-4 (P0..P5a, RGW-1 to RGW-4) is IMPLEMENTED and verified. P5b and RGW-5 rows are pending. Record the commit, the finish time, the total time, and the summed test counts (unit and integration, across all modules).

**The evidence sections** (`docs/superpowers/evidence/RGW-4-gate.md`), the same as `docs/superpowers/evidence/RGW-3-gate.md`:

1. **Commits:** a table of task, commit and subject.
2. **What is now verified locally:** a table of requirement, component and proof.
   - RGW-UX-04:
     - the unit tests in `comply-api.spec.ts`, `labels.spec.ts`, `review-store.spec.ts`, `draft-actions.spec.ts`, `publication-store.spec.ts`, `confirm-dialog.spec.ts`, `draft-page.spec.ts` and `workbench-page.spec.ts` whose titles carry `RGWUX04`, by title;
     - the journey tests carrying `RGWUX04`, by title, with the `403 SEPARATION_OF_DUTIES` answer.
   - RGW-UX-05:
     - the unit tests in `app.spec.ts`, `queue-page.spec.ts`, `workbench-page.spec.ts` and `confirm-dialog.spec.ts` whose titles carry `RGWUX05`, by title;
     - the journey tests carrying `RGWUX05`, with the axe scan count and the Task 6 proof.
   - The RGW-3 carry items: which test closes each.
3. **Bundle:** the Task 3 size table (initial total, and each lazy chunk).
4. **Gaps closed:**
   - operators validate, approve, reject and publish drafts in the UI, with confirmation where it cannot be undone;
   - separation of duties is explained before the operator tries, and the server still enforces it;
   - unknown codes show as themselves;
   - the journey passes axe and works by keyboard alone, against the real API;
   - each RGW-3 "Still open" item tagged RGW-4, one line each.
5. **Gate B decisions applied:** D1–D12, with the human's approval words.
6. **PROC-04: changed assertions:** the Task 4 list, verbatim. List any other change found in the task reports.
7. **Security pass:** the Step 3 results.
8. **Accessibility pass:** the Step 4 table.
9. **Web checks:** the Step 1 result lines, and the Task 5 server checks.
10. **Gate build:** the command, commit, result, finish time, total time and test counts.
11. **Still open:**
    - `comply-web` Terraform, `COMPLY_WEB_ORIGINS`, image registry and signing, the dev deploy and the one dev AI run (RGW-5, each separately approved).
    - RGW-5 hardening: a tab left open across a deploy; reCAPTCHA hosts in the CSP if Identity Platform enforces it.
    - The journey does not verify a Firebase token (D7); the RGW-5 dev deploy does.
    - The `web-journey` CI job has not run yet; it first runs when the branch is pushed.
    - The drafts list has no unit test; Playwright covers it.
    - Every other RGW-3 "Still open" item not closed here, carried as is.
12. **PROC-08:** left as "Pending human approval."

- [ ] **Step 7: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git add platform/README.md
git add docs/superpowers/evidence/RGW-4-gate.md
git commit -m "Record the RGW-4 publication and accessibility gate evidence"
```

Then stop for PROC-08. Silence is not approval.
