# RGW-3 — Rule Governance Workbench review: drafts, AI proposal queue and workbench Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- An operator finds drafts and their AI proposals without knowing any ID: a drafts list, a read-only draft detail, and a proposal queue that opens on undecided proposals and moves with `j`/`k` (RGW-UX-01).
- The workbench shows the cited source text beside the proposal: a readable predicate tree, a raw AST toggle, required facts, every ambiguity, both confidences as separate labels and the verifier findings. There is no confidence sort, no bulk accept, and Accept stays disabled until the source panel has been opened (RGW-UX-02).
- Accept, and reject with a reason code, go through the existing commands. Nothing shows as decided until the server answers; the item is then read again, and a conflict names the state it is in now (RGW-UX-03).
- The RGW-2 carry items tagged RGW-3 close: the OnPush lint rule, sign-out when the token refresh fails, one shared sign-out for concurrent 401s, and a handled `signOut()` rejection.
- Lazy-loaded chunks get the immutable cache header too (a gap found in the planning spike).
- Everything is proven on one machine. Nothing is planned, applied, pushed or deployed.

**Architecture:**
- Routes: `/sign-in` stays open. A guarded parent route holds lazy-loaded children: `''` → `drafts`, `drafts`, `drafts/:draftId`, `drafts/:draftId/proposals` (query `status`), and `drafts/:draftId/proposals/:proposalId`. `withComponentInputBinding()` binds the route and query parameters to component inputs. `features/home` is deleted.
- `core/api/ComplyApi` gains the six RGW-1 reads and the two existing proposal commands. Only it builds API URLs, and it encodes every ID.
- `core/auth`:
  - `AuthService.endSession()` signs out and opens sign-in once, however many calls fail together.
  - `signOut()` swallows a provider rejection.
  - The interceptor ends the session when the refresh itself fails, and no longer imports the Router.
- `core/errors`: `changedMessage(now)` adds "It is now X." to the conflict message.
- `shared/`:
  - `data/PagedList<T>`: cursor paging with "Load more", and dropping of stale pages.
  - `ui/labels.ts`: operator labels for statuses, states, findings, reasons and actions.
  - `ui/DecisionHistory`: the decision table.
- `features/drafts`: `DraftsPage` (list) and `DraftPage` (read-only detail, with links into the queue by status).
- `features/proposals`:
  - pure view helpers: `rule-proposal.ts` (the rule-proposal/1 document and the unit text), `predicate-view.ts` (predicate/1 to lines), `queue-filter.ts` (filters and `j`/`k`);
  - components: `PredicateTree`, `QueuePage`, `WorkbenchPage`;
  - `ReviewStore`, provided per workbench, which owns reads, commands, conflicts and "next undecided".
- `web/nginx/default.conf.template`: the hashed-asset pattern accepts the base64url alphabet that lazy chunk names use.
- `web/e2e`: the fakes serve `e2e/fixtures/review-catalog.json`, which holds real normalizer units and proposals valid against `rule-proposal/1`. `review.spec.ts` walks the journey.
- `comply-adapters`: `ReviewCatalogFixtureTest` checks the fixture against the schema and the golden normalizer output.

**Tech Stack:** unchanged from RGW-2. Angular 22.3.2 (standalone, zoneless, OnPush, signals), Angular Material/CDK 22.3.2, Firebase JS SDK 13.4.0, RxJS 7.8.2, TypeScript 6.0.3, Vitest through `ng test`, ESLint 10.16.0 with angular-eslint 22.8.0, Playwright 1.65.2 (Chromium), nginx-unprivileged 1.30.6. Java side: JUnit 5, AssertJ, Jackson, networknt JSON Schema via `OfflineJsonSchemas`. No new dependency.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md`:
  - §3 rows RGW-UX-01..03;
  - §6 (journey, workbench, results table, accessibility);
  - §7 (caching, no external links);
  - §8 (UI tests);
  - §9 (RGW-3 scope);
  - §11 (fixtures follow `rule-proposal/1` and are validated in tests).
  - Gate A was approved on 2026-12-05 and recorded in a8218ea.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs. Register rows RGW-UX-01..03 are in section A.24, with verification `P`.
- RGW-2 carry items: `docs/superpowers/evidence/RGW-2-gate.md` §10, "Still open", items marked RGW-3. RGW-1 left none for RGW-3.
- The Gate B decisions below amend the RGW spec once approved.

**Status:** Approved at Gate B (human, 2026-12-06, "Subagent driven", on fa4c480), with D1–D12 as written.

## Decisions for Gate B

These came out of a planning spike: the RGW-2 `web/` workspace copied to the session scratchpad, extended, linted, unit-tested, built into the nginx image and run under Playwright. Every code block below comes from that spike, which passes 45 unit tests, 18 Playwright tests, `lint`, `lint:rules` and the new Java fixture test. D2, D5, D6, D7 and D10 add detail the approved spec does not have, so they need a human answer.

1. **D1: scope.**
   - In: the drafts list, a read-only draft detail, the proposal queue, and the workbench with accept and reject.
   - Out, to RGW-4: draft validate, approve, reject and publish; their confirmation dialogs; the real-API Playwright journey on Testcontainers; the axe scan.
   - The journey in RGW-3 ends at "All proposals in this draft are decided." with a link back to the draft.
2. **D2: lazy routes, and sign-in lands on the drafts list.**
   - Each feature page is a lazy chunk. The initial bundle stays near 600 kB (spike: 599.77 kB raw, 140.54 kB transferred), under the 700 kB warning. The largest lazy chunk is the workbench (41.80 kB).
   - `/` redirects to `/drafts`. Page titles: "Drafts · Comply", "Draft · Comply", "Proposals · Comply", "Review proposal · Comply".
   - `withComponentInputBinding()` passes `:draftId`, `:proposalId` and `?status` to component inputs.
3. **D3: lists.**
   - `PagedList<T>` loads the first page on start and adds the next page on "Load more". It drops a page that arrives after the list started again.
   - Drafts load 25 at a time and proposals 50 at a time, in server order (unit locator). Nothing sorts by confidence.
   - The queue opens on "Awaiting review" (`AI_PROPOSED`). Its filters are Awaiting review, Verifier failed, Accepted, Rejected and All, each with the draft's count; All has none. An unknown `status` value opens the default.
   - The queue shows both confidences and the finding count as plain columns, with no sorting.
4. **D4: keyboard.**
   - `j` and `k` move focus between the queue rows, and Enter opens the focused row (it is a link). They are ignored while typing or with a modifier held.
   - The workbench has no single-key commands. After a decision, a "Next proposal to review" link appears.
   - Focus moves to the result message after each command.
5. **D5: the workbench against automation bias.**
   - The source panel starts closed. "Show source text" opens it (`aria-expanded`). Accept stays disabled until it has been opened for this proposal; moving to another proposal closes it again.
   - Reject needs a reason, and none is preselected. The reasons are `NOT_ENTAILED`, `CITATION_WRONG`, `LOGIC_ERROR`, `OUT_OF_SCOPE` and `OTHER`.
   - When the status is `VERIFIER_FAILED`, a banner (`role="note"`) says so and only Reject is offered.
   - Verifier findings sit above the buttons. Both confidences are separate labelled values.
   - The predicate tree uses the real operation and fact names. Unknown nodes say "Not recognised; see the raw AST." Nesting stops at depth 32. The raw AST is a toggle showing the JSON.
   - Unit text is read from the normalizer's stored body (eCFR sections, paragraphs and definitions; NIST controls, parts and parameters; withdrawn controls marked). It is shown by interpolation only, so markup in the text appears as text. The panel also shows the locator, source ID and edition.
6. **D6: commands and results.**
   - Accept and Reject are offered only when `/v1/me` has `CATALOG_REVIEWER`, the draft is `DRAFT_AI_PROPOSED`, and the status allows it (Accept: `AI_PROPOSED`; Reject: `AI_PROPOSED` or `VERIFIER_FAILED`). Otherwise the page says "No decision can be made here: <status>, draft <state>." The server still decides every command.
   - While a command is in flight, both buttons are disabled and "Sending…" shows. Nothing changes to decided before the answer arrives (no optimistic update).
   - After every command, success or failure, the draft and the proposal are read again.
   - Success shows "Proposal accepted." or "Proposal rejected." and finds the next undecided proposal: `AI_PROPOSED` first, then `VERIFIER_FAILED`. If there is none, it says "All proposals in this draft are decided."
   - A conflict (`ILLEGAL_TRANSITION`, `CONCURRENT_UPDATE`, `PUBLICATION_CONFLICT`) shows "This item changed since you opened it. It is now <status> (draft: <state>)." The values come from the item just read. This closes the "now X" part RGW-2 D8 left to RGW-3.
   - A late answer for a proposal that is no longer open is dropped.
7. **D7: the review fixture is real normalizer output, checked in Java.**
   - `web/e2e/fixtures/review-catalog.json` holds 2 drafts (`d-hipaa-0001`, `d-nist-0001`) and 4 proposals that cite 6 units. Every cited unit is copied unchanged (locator, kind, body) from the golden files in `platform/comply-adapters/src/test/resources/fixtures/normalize/golden/`.
   - One ambiguity contains `<b>…</b>`, so the journey proves that text is never rendered as markup.
   - `ReviewCatalogFixtureTest` (comply-adapters, tagged `RGW-UX-02`) validates each proposal against `rule-proposal/1`. It checks that each cited unit is a golden unit with the same kind and body, and is listed in `supportingLocators`. The spike confirmed that changing one body makes it fail.
   - This meets spec §11: "fixtures must follow the `rule-proposal/1` schema and are validated against it in tests".
8. **D8: the Playwright fakes model the server's transitions.**
   - The fakes serve the fixture through `page.route` and apply accept and reject with the server's rules: draft `DRAFT_AI_PROPOSED`; accept from `AI_PROPOSED`; reject from `AI_PROPOSED` or `VERIFIER_FAILED`; otherwise `409 ILLEGAL_TRANSITION`.
   - Options: `catalog`, `roles`, `concurrentUpdateOn` (another reviewer decides first, then `409 CONCURRENT_UPDATE`), `proposalsDisabled` (`404 FEATURE_DISABLED`), and `holdCommands`.
   - The fakes record `meAuthorizations` apart from `apiAuthorizations`. Sign-in now lands on the drafts list, which makes a second API call. Three sign-in tests change for this; Task 7 and the evidence list each changed assertion (PROC-04).
9. **D9: the RGW-2 carry items.**
   - `@angular-eslint/prefer-on-push-component-change-detection: error`.
   - A failed `getIdToken(true)` ends the session. Concurrent 401s share one sign-out and one navigation (`AuthService.endSession`).
   - `signOut()` handles a provider rejection, and sign-in still opens.
   - `watchCspViolations` now also runs in the review journey.
10. **D10: lazy chunks are immutable.**
    - Entry files are named with upper case and digits (`main-YHQSMEII.js`), but lazy chunks use the base64url alphabet (`chunk-B4IMO66_.js`). The RGW-2 pattern `[A-Z0-9]{8}` missed them, so they were served `no-cache`.
    - The pattern becomes `^/[A-Za-z0-9_-]+-[A-Za-z0-9_-]{8}\.(js|css)$`. This amends the RGW-2 fixed value "8 uppercase letters or digits".
    - A new header test checks every chunk named in `main-*.js`, and the 404 test gains a lower-case chunk name.
11. **D11: no external links.** The workbench shows locators as text. The spec allows only `https` registry URLs, and RGW-3 shows none. The journey test asserts that `main` has no `http` link.
12. **D12: test layers.**
    - Unit tests cover the logic: `ComplyApi`, `PagedList`, the view helpers, `ReviewStore`, `WorkbenchPage` and the interceptor.
    - The drafts and queue pages are covered by Playwright only. This is a known gap for the evidence.
    - A short manual accessibility pass goes in the evidence, as in RGW-2 D18c. The axe scan stays in RGW-4.

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.**
  - A test method's name starts with the ID(s) without hyphens and carries one `@Tag` per ID. The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4).
  - An untagged `@Test` is forbidden.
  - The only ID used in Java here is `RGW-UX-02`.
- **Requirement IDs in web tests.** `web/` is not scanned by the traceability check. Each spec title still starts with the ID(s) without hyphens (`RGWUX02 …`), so the evidence can name it.
- **Implements markers.**
  - Each new web source file that implements a row carries a first-line `// implements: …` comment, as the code blocks show. Templates, styles and spec files carry none.
  - The Java fixture test carries `@Implements({"RGW-UX-02"})`.
- **Angular style.**
  - Standalone components only, `ChangeDetectionStrategy.OnPush` (now enforced by lint), signals for state, and `inject()` instead of constructor parameters.
  - Selector prefix `app`. Templates use interpolation only.
  - No `console`, no `innerHTML`, no `bypassSecurityTrust*`.
- **No new dependency.** `package.json` and `package-lock.json` do not change.

### Architecture rules

- `core/` holds code shared across features; `shared/` holds UI and data helpers used by more than one feature; `features/` holds one folder per screen area. Nothing under `core/` or `shared/` imports from `features/`.
- Only `ComplyApi` builds API URLs. Only `FirebaseIdentityClient` imports `firebase/*`.
- The browser has no state machine of its own. It offers a command only when the server's state and the `/v1/me` roles allow it, and the server decides.
- No token or `Me` value is ever written to `localStorage`, `sessionStorage`, IndexedDB, cookies, the URL or the console.
- Source and proposal text from the API is untrusted. It is shown by interpolation only, and never as HTML or a link.

### Safety

- **Network.**
  - No test contacts any host other than `localhost`. Playwright fakes the Identity Toolkit, Secure Token and API calls with `page.route`; there is no catch-all route. The control that stops any other request is the served CSP: `default-src 'self'`, and `connect-src` lists only the three hosts the fakes route. The fake API origin is `http://localhost:9`, which nothing listens on.
  - No live-authority crawling, and sources are never downloaded again. The fixture is built from committed golden files only.
- **Cloud.** The P5b deploy approval does not cover this plan. No `terraform`, no `gcloud`, no GCP authentication, no image push, no deploy.
- **Credentials.** Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Fakes are the literal strings `fake-api-key`, `operators-e2e`, `not-a-real-password` and generated fake JWTs. New gitleaks allowlist entries need a human decision.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. The root `Readme.md` is not edited.
- **`.github/workflows/ci.yml` is not edited.** The existing `web` job already runs every new web test.
- **Git.**
  - Make local commits for each task on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json`, `.superpowers/`, `ops/p5b/__pycache__/`, `web/.vscode/`, `web/node_modules/`, `web/dist/`, `web/.angular/`, `web/playwright-report/` or `web/test-results/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own (the command guard refuses compound git commands).
- **Never weaken a test (PROC-04).** The only changed assertions are the sign-in test changes listed in Task 7. Report any other change to an existing test, and list it in the evidence (Task 8).
- **Shell.** Never `cd` in a command. Run npm with `npm --prefix web …` from the worktree root. Use literal paths, never shell variables, inside paths. Quote globs in zsh.
- **Code blocks** show each new or changed file in full, exactly as it was verified in the spike. Copy them verbatim.

### Build commands

Run from the worktree root. Check `pgrep -fl java | grep plexus-classworlds` first, and never run two Maven builds at once.

- Java normal (Task 2 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-2`
- Java gate (Task 8 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-3 -Dcomply.gate=true`
- Java single unit test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am test -Dtest=ReviewCatalogFixtureTest -Dsurefire.failIfNoSpecifiedTests=false`
- Web, all from the worktree root:
  - `npm --prefix web ci`
  - `npm --prefix web run api:check`
  - `npm --prefix web run lint`
  - `npm --prefix web run lint:rules`
  - `npm --prefix web test`
  - `npm --prefix web run build`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`
- npm, Docker and Playwright need the sandbox off (`dangerouslyDisableSandbox: true`) in this harness.
- `api:check` must run from the worktree copy of `web/`: it reads `../platform/comply-api/src/main/resources/openapi/admin-catalog.yaml`.

### Fixed values

- Routes:
  - `/sign-in` (open, "Sign in · Comply");
  - `/` → `/drafts` (guarded);
  - `/drafts` ("Drafts · Comply");
  - `/drafts/:draftId` ("Draft · Comply");
  - `/drafts/:draftId/proposals?status=<filter>` ("Proposals · Comply");
  - `/drafts/:draftId/proposals/:proposalId` ("Review proposal · Comply");
  - `**` → `/`.
- Page sizes: drafts `25`, proposals `50`. Proposal lists always send `view=summary`.
- Queue default filter: `AI_PROPOSED`.
- Predicate depth cap: `32`.
- Messages:
  - conflict: "This item changed since you opened it. It is now <status label> (draft: <state label>).";
  - `FEATURE_DISABLED`: "AI proposals are off in this environment.";
  - success: "Proposal accepted." / "Proposal rejected.";
  - end of queue: "All proposals in this draft are decided.";
  - in flight: "Sending…".
- Cache rule for build output: files named `<name>-<8 characters from A-Z a-z 0-9 _ ->.js|css` get `public, max-age=31536000, immutable` when served and `no-store` on an error. Every other RGW-2 cache rule is unchanged.
- Fixture: `web/e2e/fixtures/review-catalog.json`; drafts `d-hipaa-0001` (proposals `p-0001`, `p-0002`, `p-0003`) and `d-nist-0001` (`p-0101`); 4 proposals, 6 cited units.
- Playwright: port 8081, image tag `comply-web:e2e`, fake API `http://localhost:9`, fake tenant `operators-e2e`.

---

### Task 1: The RGW-2 carry items: OnPush lint rule, session end and sign-out failures

**Files:**
- Modify: `web/eslint.config.js`
- Modify: `web/src/app/core/auth/auth.service.ts`
- Modify: `web/src/app/core/auth/auth.interceptor.ts`
- Modify: `web/src/app/core/auth/auth.interceptor.spec.ts`

**Interfaces:**
- Consumes: the RGW-2 `AuthService`, `IDENTITY_CLIENT`, `IdentityClient`, `authInterceptor`, `safeReturnUrl`.
- Produces:
  - `AuthService.signOut(): Promise<void>` never rejects.
  - `AuthService.endSession(): Promise<void>` signs out and navigates to `/sign-in?returnUrl=<current path>` (or stays on `/sign-in`), once for all callers while one is running.
  - `authInterceptor` calls `void auth.endSession()` after a second 401 or a failed refresh, and rethrows the 401. Any other second failure is rethrown as is.

- [ ] **Step 1: Write the failing tests**

Replace `web/src/app/core/auth/auth.interceptor.spec.ts` with:

```typescript
import { HttpClient, provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { authInterceptor } from './auth.interceptor';
import { IDENTITY_CLIENT, type IdentityClient } from './identity-client';

const API = 'https://api.example.test';

class FakeIdentity implements IdentityClient {
  readonly requests: boolean[] = [];
  signedOut = false;
  signOutCalls = 0;
  refreshFails = false;
  signOutFails = false;
  signIn = () => Promise.resolve();
  idToken(forceRefresh: boolean): Promise<string | null> {
    this.requests.push(forceRefresh);
    if (forceRefresh && this.refreshFails) {
      return Promise.reject(new Error('auth/user-token-expired'));
    }
    return Promise.resolve(forceRefresh ? 'fresh-token' : 'cached-token');
  }
  signOut(): Promise<void> {
    this.signedOut = true;
    this.signOutCalls += 1;
    return this.signOutFails ? Promise.reject(new Error('auth/network-request-failed')) : Promise.resolve();
  }
}

describe('authInterceptor', () => {
  let identity: FakeIdentity;
  let http: HttpClient;
  let backend: HttpTestingController;

  beforeEach(() => {
    identity = new FakeIdentity();
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(withInterceptors([authInterceptor])),
        provideHttpClientTesting(),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'fake-api-key', operatorTenantId: 't' } },
        { provide: IDENTITY_CLIENT, useValue: identity },
      ],
    });
    http = TestBed.inject(HttpClient);
    backend = TestBed.inject(HttpTestingController);
  });

  afterEach(() => backend.verify());

  async function flushMicrotasks(): Promise<void> {
    await new Promise((resolve) => setTimeout(resolve));
  }

  it('RGWWEB02 sends the token to the API origin only', async () => {
    const api = firstValueFrom(http.get(`${API}/v1/me`));
    const other = firstValueFrom(http.get('https://elsewhere.example.test/x'));
    await flushMicrotasks();
    const toApi = backend.expectOne(`${API}/v1/me`);
    expect(toApi.request.headers.get('Authorization')).toBe('Bearer cached-token');
    toApi.flush({});
    const toOther = backend.expectOne('https://elsewhere.example.test/x');
    expect(toOther.request.headers.has('Authorization')).toBe(false);
    toOther.flush({});
    await Promise.all([api, other]);
  });

  it('RGWWEB02 sends no token to origins that only look like the API origin', async () => {
    const lookalikes = [`${API}.evil.example.test/x`, 'http://api.example.test/x'];
    const calls = lookalikes.map((url) => firstValueFrom(http.get(url)));
    await flushMicrotasks();
    for (const url of lookalikes) {
      const request = backend.expectOne(url);
      expect(request.request.headers.has('Authorization'), url).toBe(false);
      request.flush({});
    }
    await Promise.all(calls);
  });

  it('RGWWEB02 refreshes once on 401 and retries with the fresh token', async () => {
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await flushMicrotasks();
    const retry = backend.expectOne(`${API}/v1/me`);
    expect(retry.request.headers.get('Authorization')).toBe('Bearer fresh-token');
    retry.flush({ ok: true });
    await expect(result).resolves.toEqual({ ok: true });
    expect(identity.requests).toEqual([false, true]);
    expect(identity.signedOut).toBe(false);
  });

  it('RGWWEB02 signs out and opens sign-in after a second 401', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    await flushMicrotasks();
    expect(identity.requests).toEqual([false, true]);
    expect(identity.signedOut).toBe(true);
    expect(navigate).toHaveBeenCalledWith(['/sign-in'], { queryParams: { returnUrl: '/' } });
  });

  it('RGWWEB02 ends the session when the token refresh itself fails', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    identity.refreshFails = true;
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    await flushMicrotasks();
    expect(identity.requests).toEqual([false, true]);
    expect(identity.signOutCalls).toBe(1);
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/sign-in'], { queryParams: { returnUrl: '/' } });
  });

  it('RGWWEB02 calls that fail together sign out and navigate once', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    const results = [firstValueFrom(http.get(`${API}/a`)), firstValueFrom(http.get(`${API}/b`))];
    await flushMicrotasks();
    for (const path of ['/a', '/b']) {
      backend.expectOne(`${API}${path}`).flush(null, { status: 401, statusText: 'Unauthorized' });
    }
    await flushMicrotasks();
    for (const path of ['/a', '/b']) {
      backend.expectOne(`${API}${path}`).flush(null, { status: 401, statusText: 'Unauthorized' });
    }
    for (const result of results) {
      await expect(result).rejects.toMatchObject({ status: 401 });
    }
    await flushMicrotasks();
    expect(identity.signOutCalls).toBe(1);
    expect(navigate).toHaveBeenCalledOnce();
  });

  it('RGWWEB02 still opens sign-in when the provider sign-out fails', async () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    identity.signOutFails = true;
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 401, statusText: 'Unauthorized' });
    await expect(result).rejects.toMatchObject({ status: 401 });
    await flushMicrotasks();
    expect(identity.signOutCalls).toBe(1);
    expect(navigate).toHaveBeenCalledExactlyOnceWith(['/sign-in'], { queryParams: { returnUrl: '/' } });
  });

  it('RGWWEB02 passes other errors through without a retry', async () => {
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 403, statusText: 'Forbidden' });
    await expect(result).rejects.toMatchObject({ status: 403 });
    expect(identity.requests).toEqual([false]);
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test` (sandbox off)
Expected: FAIL. The three new tests fail (`ends the session when the token refresh itself fails`, `calls that fail together sign out and navigate once`, `still opens sign-in when the provider sign-out fails`), with no sign-out recorded or a rejected promise.

- [ ] **Step 3: Implement**

Replace `web/src/app/core/auth/auth.service.ts` with:

```typescript
// implements: RGW-WEB-02
import { Injectable, computed, inject, signal } from '@angular/core';
import { Router } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { ComplyApi } from '../api/comply-api';
import type { Me } from '../api/me';
import { IDENTITY_CLIENT } from './identity-client';

/** Who is signed in, as the API sees it. The ID token itself is never held here. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly identity = inject(IDENTITY_CLIENT);
  private readonly api = inject(ComplyApi);
  private readonly router = inject(Router);
  private readonly current = signal<Me | null>(null);
  private ending: Promise<void> | null = null;

  readonly me = this.current.asReadonly();
  readonly signedIn = computed(() => this.current() !== null);

  /** Signs in, then asks the API who this is; if the API refuses, the Firebase session is ended too. */
  async signIn(email: string, password: string): Promise<void> {
    await this.identity.signIn(email, password);
    try {
      this.current.set(await firstValueFrom(this.api.me()));
    } catch (error) {
      await this.identity.signOut();
      throw error;
    }
  }

  idToken(forceRefresh: boolean): Promise<string | null> {
    return this.identity.idToken(forceRefresh);
  }

  /**
   * Never rejects. The operator is cleared first; if the provider then fails to sign out, nothing is left to clear,
   * because Firebase keeps the session in memory only and a reload ends it.
   */
  async signOut(): Promise<void> {
    this.current.set(null);
    try {
      await this.identity.signOut();
    } catch {
      // Nothing to report: the in-memory session is gone with the page and no token is stored.
    }
  }

  /**
   * Ends the session after the API refused a fresh token, then opens sign-in with the page to come back to. Calls
   * that fail together share one sign-out and one navigation.
   */
  endSession(): Promise<void> {
    if (this.ending === null) {
      const returnUrl = this.router.url;
      this.ending = this.signOut()
        .then(() =>
          returnUrl.startsWith('/sign-in')
            ? undefined
            : this.router.navigate(['/sign-in'], { queryParams: { returnUrl } }),
        )
        .then(
          () => undefined,
          () => undefined,
        )
        .finally(() => {
          this.ending = null;
        });
    }
    return this.ending;
  }
}
```

Replace `web/src/app/core/auth/auth.interceptor.ts` with:

```typescript
// implements: RGW-WEB-02
import { HttpErrorResponse, type HttpInterceptorFn, type HttpRequest } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { AuthService } from './auth.service';

/**
 * Adds the ID token to calls to the API origin only. On a 401 it refreshes the token once and retries. A second 401,
 * or a refresh the identity provider refuses, ends the session and opens sign-in; the caller sees the 401.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const apiOrigin = inject(APP_CONFIG).apiOrigin;
  if (!request.url.startsWith(apiOrigin + '/')) {
    return next(request);
  }
  const auth = inject(AuthService);
  const withToken = (token: string | null): HttpRequest<unknown> =>
    token === null ? request : request.clone({ setHeaders: { Authorization: `Bearer ${token}` } });
  return from(auth.idToken(false)).pipe(
    switchMap((token) => next(withToken(token))),
    catchError((first: unknown) => {
      if (!isUnauthorized(first)) {
        return throwError(() => first);
      }
      return from(auth.idToken(true)).pipe(
        switchMap((token) => next(withToken(token))),
        catchError((second: unknown) => {
          if (second instanceof HttpErrorResponse && !isUnauthorized(second)) {
            return throwError(() => second);
          }
          void auth.endSession();
          return throwError(() => (isUnauthorized(second) ? second : first));
        }),
      );
    }),
  );
};

function isUnauthorized(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 401;
}
```

- [ ] **Step 4: Run the tests**

Run: `npm --prefix web test`
Expected: PASS, 17 tests in 5 files.

- [ ] **Step 5: Add the OnPush lint rule**

Replace `web/eslint.config.js` with:

```javascript
// implements: RGW-WEB-01
// @ts-check
const eslint = require('@eslint/js');
const { defineConfig } = require('eslint/config');
const tseslint = require('typescript-eslint');
const angular = require('angular-eslint');

// Untrusted text (crawled sources, AI output) must reach the page only through Angular's escaping interpolation.
const UNSAFE_HTML_MESSAGE = 'Render text with interpolation; raw HTML sinks are not allowed in comply-web.';

module.exports = defineConfig([
  {
    ignores: ['src/app/core/api/generated/**', 'dist/**', '.angular/**', 'playwright-report/**', 'test-results/**'],
  },
  {
    files: ['**/*.ts'],
    extends: [
      eslint.configs.recommended,
      tseslint.configs.recommended,
      tseslint.configs.stylistic,
      angular.configs.tsRecommended,
    ],
    processor: angular.processInlineTemplates,
    rules: {
      '@angular-eslint/directive-selector': ['error', { type: 'attribute', prefix: 'app', style: 'camelCase' }],
      '@angular-eslint/component-selector': ['error', { type: 'element', prefix: 'app', style: 'kebab-case' }],
      '@angular-eslint/prefer-on-push-component-change-detection': 'error',
      'no-console': 'error',
      'no-restricted-syntax': [
        'error',
        { selector: "Identifier[name=/^bypassSecurityTrust/]", message: UNSAFE_HTML_MESSAGE },
        { selector: "Identifier[name=/^(innerHTML|outerHTML)$/]", message: UNSAFE_HTML_MESSAGE },
        { selector: "Identifier[name='insertAdjacentHTML']", message: UNSAFE_HTML_MESSAGE },
        { selector: "MemberExpression[property.name='write'][object.name='document']", message: UNSAFE_HTML_MESSAGE },
        { selector: "Literal[value=/^(innerHTML|outerHTML)$/i]", message: UNSAFE_HTML_MESSAGE },
        { selector: "MemberExpression[object.name='document'][property.name='writeln']", message: UNSAFE_HTML_MESSAGE },
      ],
    },
  },
  {
    files: ['**/*.html'],
    extends: [angular.configs.templateRecommended, angular.configs.templateAccessibility],
    rules: {
      'no-restricted-syntax': [
        'error',
        { selector: "BoundAttribute[name=/^(innerHTML|outerHTML)$/i]", message: UNSAFE_HTML_MESSAGE },
      ],
    },
  },
]);
```

- [ ] **Step 6: Prove the rule fires, then restore**

In Angular 22, OnPush is the default when `changeDetection` is omitted. The rule flags a component that opts out with `ChangeDetectionStrategy.Eager` (or the deprecated `Default`).

1. In `web/src/app/core/auth/sign-in-page.ts`, change `changeDetection: ChangeDetectionStrategy.OnPush,` to `changeDetection: ChangeDetectionStrategy.Eager,`.
2. Run `npm --prefix web run lint`. Expected: FAIL with `@angular-eslint/prefer-on-push-component-change-detection` on `sign-in-page.ts` ("Components should not opt out of the default ChangeDetectionStrategy.OnPush change detection strategy").
3. Edit the line back to `ChangeDetectionStrategy.OnPush`. `git diff -- web/src/app/core/auth/sign-in-page.ts` prints nothing.
4. Run `npm --prefix web run lint`. Expected: "All files pass linting."

Record the failing lint line in the task report.

- [ ] **Step 7: Run the remaining web checks**

Run: `npm --prefix web run lint:rules`, then `npm --prefix web run build`.
Expected: both pass.

- [ ] **Step 8: Commit**

```bash
git add web/eslint.config.js
git add web/src/app/core/auth/auth.service.ts
git add web/src/app/core/auth/auth.interceptor.ts
git add web/src/app/core/auth/auth.interceptor.spec.ts
git commit -m "End the session once when token refresh or sign-out fails, and lint for OnPush"
```

---

### Task 2: The review fixture and its Java check

**Files:**
- Create: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ReviewCatalogFixtureTest.java`
- Create: `web/e2e/fixtures/review-catalog.json`

**Interfaces:**
- Consumes:
  - `OfflineJsonSchemas.classpath(String)` (comply-adapters, existing);
  - `comply/schemas/rule-proposal/1/rule-proposal.schema.json` (existing);
  - the golden files `hipaa-part-160.json`, `hipaa-part-162.json`, `hipaa-part-164.json`, `nist-catalog-excerpt.json` (existing, `{run, units}`).
- Produces:
  - the fixture `web/e2e/fixtures/review-catalog.json`, `{"drafts": [{draft, latestValidation, history, proposals: [{proposalId, unitLocator, status, proposal, findings, citedUnits, history, modelId, promptVersion, stagedAt}]}]}`. Task 7's fakes read it;
  - `ReviewCatalogFixtureTest#RGWUX02_theReviewFixtureHoldsValidProposalsAndUnchangedNormalizerUnits`.

- [ ] **Step 1: Write the failing test**

Create `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ReviewCatalogFixtureTest.java`:

```java
package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The web review tests (web/e2e) serve a fixed catalog. This test keeps that fixture honest: every proposal is valid
 * rule-proposal/1, and every cited unit is a unit the real normalizer produced, copied unchanged from a golden file.
 */
@Implements({"RGW-UX-02"})
class ReviewCatalogFixtureTest {
    private static final Path FIXTURE = Path.of("..", "..", "web", "e2e", "fixtures", "review-catalog.json");
    private static final Path GOLDEN = Path.of("src/test/resources/fixtures/normalize/golden");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Map<String, JsonNode> goldenUnits() throws Exception {
        Map<String, JsonNode> units = new HashMap<>();
        for (String name : new String[] {"hipaa-part-160.json", "hipaa-part-162.json", "hipaa-part-164.json",
                "nist-catalog-excerpt.json"}) {
            for (JsonNode unit : MAPPER.readTree(GOLDEN.resolve(name).toFile()).get("units")) {
                units.put(unit.get("locator").asText(), unit);
            }
        }
        return units;
    }

    @Test
    @Tag("RGW-UX-02")
    void RGWUX02_theReviewFixtureHoldsValidProposalsAndUnchangedNormalizerUnits() throws Exception {
        JsonSchema proposalSchema = OfflineJsonSchemas.classpath("comply/schemas/rule-proposal/1/rule-proposal.schema.json");
        Map<String, JsonNode> golden = goldenUnits();
        JsonNode drafts = MAPPER.readTree(FIXTURE.toFile()).get("drafts");
        assertThat(drafts).as("drafts").isNotEmpty();

        int proposals = 0;
        int cited = 0;
        for (JsonNode draft : drafts) {
            for (JsonNode item : draft.get("proposals")) {
                String id = item.get("proposalId").asText();
                JsonNode proposal = item.get("proposal");
                assertThat(proposalSchema.validate(proposal)).as("%s against rule-proposal/1", id).isEmpty();
                assertThat(proposal.get("unitLocator").asText()).as("%s unit", id)
                        .isEqualTo(item.get("unitLocator").asText());

                Set<String> supporting = new HashSet<>();
                proposal.get("supportingLocators").forEach(locator -> supporting.add(locator.asText()));
                assertThat(item.get("citedUnits")).as("%s cited units", id).isNotEmpty();
                for (JsonNode unit : item.get("citedUnits")) {
                    String locator = unit.get("locator").asText();
                    assertThat(supporting).as("%s supports %s", id, locator).contains(locator);
                    assertThat(golden).as("%s is a golden unit", locator).containsKey(locator);
                    assertThat(unit.get("kind")).as("%s kind", locator).isEqualTo(golden.get(locator).get("kind"));
                    assertThat(unit.get("body")).as("%s body", locator).isEqualTo(golden.get(locator).get("body"));
                    cited++;
                }
                proposals++;
            }
        }
        assertThat(proposals).isEqualTo(4);
        assertThat(cited).isEqualTo(6);
    }
}
```

The test runs with the module directory as its working directory, so `../../web` is the repo's `web/`.

- [ ] **Step 2: Run it to see it fail**

Run the Java single unit test command (Global Constraints).
Expected: FAIL with `FileNotFoundException` (or `NoSuchFileException`) for `../../web/e2e/fixtures/review-catalog.json`.

- [ ] **Step 3: Add the fixture**

Create `web/e2e/fixtures/review-catalog.json` exactly as below. It ends with one newline.

```json
{
  "drafts": [
    {
      "draft": {
        "draftId": "d-hipaa-0001",
        "state": "DRAFT_AI_PROPOSED",
        "version": 3,
        "createdAt": "2026-12-01T08:00:00Z",
        "sourceId": "ecfr-title45-hipaa",
        "requestKey": "e2e-hipaa",
        "parserId": "ecfr-full-xml",
        "unitCount": 412,
        "sourcePublished": "2026-11-19",
        "editionNote": "eCFR Title 45 as amended through 2026-11-19"
      },
      "latestValidation": null,
      "history": [],
      "proposals": [
        {
          "proposalId": "p-0001",
          "unitLocator": "ecfr:45/164/C/164.308(a)(1)(i)",
          "status": "AI_PROPOSED",
          "proposal": {
            "schemaVersion": "rule-proposal/1",
            "operation": "propose",
            "unitLocator": "ecfr:45/164/C/164.308(a)(1)(i)",
            "predicate": {
              "schemaVersion": "predicate/1",
              "root": {
                "op": "all",
                "of": [
                  {
                    "op": "fact.in",
                    "fact": "entity.kind",
                    "values": [
                      "covered_entity",
                      "business_associate"
                    ]
                  },
                  {
                    "op": "fact.equals",
                    "fact": "entity.handles_ephi",
                    "value": true
                  }
                ]
              }
            },
            "requiredFacts": [
              "entity.handles_ephi",
              "entity.kind"
            ],
            "ambiguities": [
              "Whether <b>security violations</b> include attempted violations is not stated."
            ],
            "confidence": {
              "predicate": "HIGH",
              "citation": "MEDIUM"
            },
            "supportingLocators": [
              "ecfr:45/164/C/164.308(a)(1)(i)",
              "ecfr:45/164/C/164.308"
            ]
          },
          "findings": [],
          "citedUnits": [
            {
              "locator": "ecfr:45/164/C/164.308(a)(1)(i)",
              "kind": "REQUIREMENT",
              "body": {
                "designator": "(i)",
                "heading": "Standard: Security management process.",
                "text": "Standard: Security management process. Implement policies and procedures to prevent, detect, contain, and correct security violations."
              }
            },
            {
              "locator": "ecfr:45/164/C/164.308",
              "kind": "SECTION",
              "body": {
                "heading": "§ 164.308 Administrative safeguards.",
                "section": "164.308"
              }
            }
          ],
          "history": [],
          "modelId": "gemini-e2e",
          "promptVersion": "rule-proposal/1",
          "stagedAt": "2026-12-01T08:10:00Z"
        },
        {
          "proposalId": "p-0002",
          "unitLocator": "ecfr:45/164/C/164.308(a)(1)(ii)(A)",
          "status": "AI_PROPOSED",
          "proposal": {
            "schemaVersion": "rule-proposal/1",
            "operation": "propose",
            "unitLocator": "ecfr:45/164/C/164.308(a)(1)(ii)(A)",
            "predicate": {
              "schemaVersion": "predicate/1",
              "root": {
                "op": "exception",
                "locator": "ecfr:45/164/C/164.308(a)(1)(ii)(A)",
                "unless": {
                  "op": "fact.exists",
                  "fact": "entity.risk_analysis_date"
                }
              }
            },
            "requiredFacts": [
              "entity.risk_analysis_date"
            ],
            "ambiguities": [],
            "confidence": {
              "predicate": "MEDIUM",
              "citation": "HIGH"
            },
            "supportingLocators": [
              "ecfr:45/164/C/164.308(a)(1)(ii)(A)"
            ]
          },
          "findings": [],
          "citedUnits": [
            {
              "locator": "ecfr:45/164/C/164.308(a)(1)(ii)(A)",
              "kind": "REQUIREMENT",
              "body": {
                "designator": "(A)",
                "heading": "Risk analysis (Required).",
                "text": "Risk analysis (Required). Conduct an accurate and thorough assessment of the potential risks and vulnerabilities to the confidentiality, integrity, and availability of electronic protected health information held by the covered entity or business associate."
              }
            }
          ],
          "history": [],
          "modelId": "gemini-e2e",
          "promptVersion": "rule-proposal/1",
          "stagedAt": "2026-12-01T08:11:00Z"
        },
        {
          "proposalId": "p-0003",
          "unitLocator": "ecfr:45/164/C/164.308(a)(3)(i)",
          "status": "VERIFIER_FAILED",
          "proposal": {
            "schemaVersion": "rule-proposal/1",
            "operation": "propose",
            "unitLocator": "ecfr:45/164/C/164.308(a)(3)(i)",
            "predicate": {
              "schemaVersion": "predicate/1",
              "root": {
                "op": "fact.atLeast",
                "fact": "entity.workforce_count",
                "min": 1
              }
            },
            "requiredFacts": [
              "entity.workforce_count"
            ],
            "ambiguities": [
              "The paragraph does not set a workforce size."
            ],
            "confidence": {
              "predicate": "LOW",
              "citation": "LOW"
            },
            "supportingLocators": [
              "ecfr:45/164/C/164.308(a)(3)(i)"
            ]
          },
          "findings": [
            {
              "code": "NOT_ENTAILED",
              "locator": "ecfr:45/164/C/164.308(a)(3)(i)"
            }
          ],
          "citedUnits": [
            {
              "locator": "ecfr:45/164/C/164.308(a)(3)(i)",
              "kind": "REQUIREMENT",
              "body": {
                "designator": "(i)",
                "heading": "Standard: Workforce security.",
                "text": "Standard: Workforce security. Implement policies and procedures to ensure that all members of its workforce have appropriate access to electronic protected health information, as provided under paragraph (a)(4) of this section, and to prevent those workforce members who do not have access under paragraph (a)(4) of this section from obtaining access to electronic protected health information."
              }
            }
          ],
          "history": [],
          "modelId": "gemini-e2e",
          "promptVersion": "rule-proposal/1",
          "stagedAt": "2026-12-01T08:12:00Z"
        }
      ]
    },
    {
      "draft": {
        "draftId": "d-nist-0001",
        "state": "VALIDATED",
        "version": 5,
        "createdAt": "2026-11-28T08:00:00Z",
        "sourceId": "nist-sp-800-53-r5-oscal",
        "requestKey": "e2e-nist",
        "parserId": "oscal-catalog-json",
        "unitCount": 1189,
        "sourcePublished": null,
        "editionNote": null
      },
      "latestValidation": {
        "action": "VALIDATE",
        "outcome": "SUCCEEDED",
        "role": "CATALOG_REVIEWER",
        "subjectRef": "reviewer-2",
        "reason": null,
        "findings": [],
        "decidedAt": "2026-12-02T10:00:00Z"
      },
      "history": [
        {
          "action": "VALIDATE",
          "outcome": "SUCCEEDED",
          "role": "CATALOG_REVIEWER",
          "subjectRef": "reviewer-2",
          "reason": null,
          "findings": [],
          "decidedAt": "2026-12-02T10:00:00Z"
        }
      ],
      "proposals": [
        {
          "proposalId": "p-0101",
          "unitLocator": "nist:ac-2/ac-2_smt.a",
          "status": "ACCEPTED",
          "proposal": {
            "schemaVersion": "rule-proposal/1",
            "operation": "propose",
            "unitLocator": "nist:ac-2/ac-2_smt.a",
            "predicate": {
              "schemaVersion": "predicate/1",
              "root": {
                "op": "scope.includes",
                "locator": "nist:ac-2"
              }
            },
            "requiredFacts": [],
            "ambiguities": [],
            "confidence": {
              "predicate": "HIGH",
              "citation": "HIGH"
            },
            "supportingLocators": [
              "nist:ac-2/ac-2_smt.a",
              "nist:ac-2"
            ]
          },
          "findings": [],
          "citedUnits": [
            {
              "locator": "nist:ac-2/ac-2_smt.a",
              "kind": "PART",
              "body": {
                "id": "ac-2_smt.a",
                "name": "item",
                "props": [
                  {
                    "name": "label",
                    "value": "a."
                  }
                ],
                "prose": "Define and document the types of accounts allowed and specifically prohibited for use within the system;"
              }
            },
            {
              "locator": "nist:ac-2",
              "kind": "CONTROL",
              "body": {
                "class": "SP800-53",
                "group": "ac",
                "id": "ac-2",
                "links": [
                  {
                    "href": "#2956e175-f674-43f4-b1b9-e074ad9fc39c",
                    "rel": "reference"
                  },
                  {
                    "href": "#388a3aa2-5d85-4bad-b8a3-77db80d63c4f",
                    "rel": "reference"
                  },
                  {
                    "href": "#53df282b-8b3f-483a-bad1-6a8b8ac00114",
                    "rel": "reference"
                  },
                  {
                    "href": "#ac-3",
                    "rel": "related"
                  },
                  {
                    "href": "#ac-5",
                    "rel": "related"
                  },
                  {
                    "href": "#ac-6",
                    "rel": "related"
                  },
                  {
                    "href": "#ac-17",
                    "rel": "related"
                  },
                  {
                    "href": "#ac-18",
                    "rel": "related"
                  },
                  {
                    "href": "#ac-20",
                    "rel": "related"
                  },
                  {
                    "href": "#ac-24",
                    "rel": "related"
                  },
                  {
                    "href": "#au-2",
                    "rel": "related"
                  },
                  {
                    "href": "#au-12",
                    "rel": "related"
                  },
                  {
                    "href": "#cm-5",
                    "rel": "related"
                  },
                  {
                    "href": "#ia-2",
                    "rel": "related"
                  },
                  {
                    "href": "#ia-4",
                    "rel": "related"
                  },
                  {
                    "href": "#ia-5",
                    "rel": "related"
                  },
                  {
                    "href": "#ia-8",
                    "rel": "related"
                  },
                  {
                    "href": "#ma-3",
                    "rel": "related"
                  },
                  {
                    "href": "#ma-5",
                    "rel": "related"
                  },
                  {
                    "href": "#pe-2",
                    "rel": "related"
                  },
                  {
                    "href": "#pl-4",
                    "rel": "related"
                  },
                  {
                    "href": "#ps-2",
                    "rel": "related"
                  },
                  {
                    "href": "#ps-4",
                    "rel": "related"
                  },
                  {
                    "href": "#ps-5",
                    "rel": "related"
                  },
                  {
                    "href": "#ps-7",
                    "rel": "related"
                  },
                  {
                    "href": "#pt-2",
                    "rel": "related"
                  },
                  {
                    "href": "#pt-3",
                    "rel": "related"
                  },
                  {
                    "href": "#sc-7",
                    "rel": "related"
                  },
                  {
                    "href": "#sc-12",
                    "rel": "related"
                  },
                  {
                    "href": "#sc-13",
                    "rel": "related"
                  },
                  {
                    "href": "#sc-37",
                    "rel": "related"
                  }
                ],
                "props": [
                  {
                    "class": "zero-padded",
                    "name": "label",
                    "value": "AC-02"
                  },
                  {
                    "name": "label",
                    "value": "AC-2"
                  },
                  {
                    "class": "sp800-53a",
                    "name": "label",
                    "value": "AC-02"
                  },
                  {
                    "name": "sort-id",
                    "value": "ac-02"
                  },
                  {
                    "name": "implementation-level",
                    "ns": "http://csrc.nist.gov/ns/rmf",
                    "value": "organization"
                  }
                ],
                "title": "Account Management",
                "withdrawn": false
              }
            }
          ],
          "history": [
            {
              "action": "ACCEPT_PROPOSAL",
              "outcome": "SUCCEEDED",
              "role": "CATALOG_REVIEWER",
              "subjectRef": "reviewer-2",
              "reason": null,
              "findings": [],
              "decidedAt": "2026-12-02T09:15:00Z"
            }
          ],
          "modelId": "gemini-e2e",
          "promptVersion": "rule-proposal/1",
          "stagedAt": "2026-11-28T08:10:00Z"
        }
      ]
    }
  ]
}
```

- [ ] **Step 4: Run the test**

Run the Java single unit test command.
Expected: PASS, `Tests run: 1, Failures: 0`. If Maven runs with `-q` and prints nothing, read `platform/comply-adapters/target/surefire-reports/TEST-io.github.mjh5153.comply.adapters.normalize.ReviewCatalogFixtureTest.xml` and confirm `tests="1"` and `failures="0"`.

- [ ] **Step 5: Prove the check fails on a changed unit, then restore**

1. In the fixture, in the `citedUnits` of `p-0001`, change one character of the first unit's `body.heading` (for example `Standard: Security management process.` → `Standard: Securty management process.`).
2. Run the test. Expected: FAIL on `... body`.
3. Undo the edit so the file matches Step 3 exactly. Check that `git diff --no-index` against a copy from Step 3 is empty, or simply write the file from Step 3 again.
4. Run the test again. Expected: PASS.

Record the failure message in the task report.

- [ ] **Step 6: Run the full Java build**

Run the Java normal command.
Expected: BUILD SUCCESS.

- [ ] **Step 7: Commit**

```bash
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/normalize/ReviewCatalogFixtureTest.java
git add web/e2e/fixtures/review-catalog.json
git commit -m "Add the review fixture of real normalizer units and check it against rule-proposal/1"
```

---

### Task 3: ComplyApi reads and commands, and the conflict message

**Files:**
- Modify: `web/src/app/core/api/comply-api.ts`
- Create: `web/src/app/core/api/comply-api.spec.ts`
- Modify: `web/src/app/core/errors/ui-error.ts`
- Modify: `web/src/app/core/errors/ui-error.spec.ts`

**Interfaces:**
- Consumes: the generated types in `web/src/app/core/api/generated` (unchanged), `APP_CONFIG`, `Me`.
- Produces:
  - `type ProposalStatus`, `type RejectReason`, and `type ProposalQuery` (the proposal-list query without `view`);
  - `ComplyApi.me(): Observable<Me>`;
  - `listDrafts(query = {}): Observable<ListDraftsResponse>`;
  - `getDraft(draftId): Observable<DraftDetail>`;
  - `listProposals(draftId, query: ProposalQuery = {}): Observable<ProposalSummaryPage>`, which always sends `view=summary`;
  - `getProposal(draftId, proposalId): Observable<ProposalDetail>`;
  - `acceptProposal(draftId, proposalId): Observable<ProposalDecisionResponse>`, which POSTs no body;
  - `rejectProposal(draftId, proposalId, reason: RejectReason): Observable<ProposalDecisionResponse>`, which POSTs `{reason}`;
  - `changedMessage(now: string): string`.

- [ ] **Step 1: Write the failing tests**

Create `web/src/app/core/api/comply-api.spec.ts`:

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
});
```

Replace `web/src/app/core/errors/ui-error.spec.ts` with:

```typescript
import { HttpErrorResponse } from '@angular/common/http';
import { changedMessage, toUiError } from './ui-error';

function failure(status: number, body: unknown = null): HttpErrorResponse {
  return new HttpErrorResponse({ status, error: body });
}

describe('toUiError', () => {
  it('RGWWEB02 maps each conflict code to the changed message', () => {
    for (const code of ['ILLEGAL_TRANSITION', 'CONCURRENT_UPDATE', 'PUBLICATION_CONFLICT']) {
      expect(toUiError(failure(409, { status: 409, code }))).toEqual({
        kind: 'changed',
        message: 'This item changed since you opened it.',
      });
    }
  });

  it('RGWWEB02 maps separation of duties and feature disabled to the spec messages', () => {
    expect(toUiError(failure(409, { code: 'SEPARATION_OF_DUTIES' })).message).toBe(
      'A different operator must publish this draft.',
    );
    expect(toUiError(failure(404, { code: 'FEATURE_DISABLED' })).message).toBe(
      'AI proposals are off in this environment.',
    );
  });

  it('RGWWEB02 ignores codes that are object prototype keys', () => {
    for (const code of ['constructor', 'toString', '__proto__', 'hasOwnProperty']) {
      expect(toUiError(failure(409, { code }))).toEqual({
        kind: 'changed',
        message: 'This item changed since you opened it.',
      });
    }
  });

  it('RGWWEB02 falls back to the status for unknown codes and never shows server text', () => {
    const mapped = toUiError(failure(503, { code: 'SOMETHING_NEW', detail: 'stack trace here' }));
    expect(mapped).toEqual({ kind: 'unavailable', message: 'The service is unavailable. Try again shortly.' });
    expect(toUiError(failure(0)).kind).toBe('network');
    expect(toUiError(failure(401)).kind).toBe('signedOut');
    expect(toUiError(failure(422)).kind).toBe('invalid');
    expect(toUiError(new Error('boom')).kind).toBe('unavailable');
  });

  it('RGWUX03 names the state the item is in now', () => {
    expect(changedMessage('Accepted (draft: Validated)')).toBe(
      'This item changed since you opened it. It is now Accepted (draft: Validated).',
    );
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. `comply-api.spec.ts` fails to compile (`getDraft`, `listProposals`, `acceptProposal`, `rejectProposal` do not exist), and `ui-error.spec.ts` fails to import `changedMessage`.

- [ ] **Step 3: Implement**

Replace `web/src/app/core/api/comply-api.ts` with:

```typescript
// implements: RGW-WEB-02, RGW-UX-01, RGW-UX-03
import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import type { Observable } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import type {
  AcceptAiProposalData,
  DraftDetail,
  GetAiProposalData,
  GetDraftData,
  ListAiProposalsData,
  ListDraftsData,
  ListDraftsResponse,
  ProposalDecisionResponse,
  ProposalDetail,
  ProposalSummaryPage,
  RejectAiProposalData,
  RejectRequest,
} from './generated';
import type { Me } from './me';

export type ProposalStatus = ProposalSummaryPage['items'][number]['status'];
export type RejectReason = RejectRequest['reason'];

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

Replace `web/src/app/core/errors/ui-error.ts` with:

```typescript
// implements: RGW-WEB-02
import { HttpErrorResponse } from '@angular/common/http';
import type { Problem } from '../api/generated';

export type UiErrorKind =
  | 'changed'
  | 'separationOfDuties'
  | 'featureDisabled'
  | 'signedOut'
  | 'forbidden'
  | 'notFound'
  | 'invalid'
  | 'unavailable'
  | 'network';

/** What the operator is told. Never contains server text, tokens or stack traces. */
export interface UiError {
  readonly kind: UiErrorKind;
  readonly message: string;
}

const MESSAGES: Record<UiErrorKind, string> = {
  changed: 'This item changed since you opened it.',
  separationOfDuties: 'A different operator must publish this draft.',
  featureDisabled: 'AI proposals are off in this environment.',
  signedOut: 'Your session ended. Sign in again.',
  forbidden: 'Your account cannot do this.',
  notFound: 'This item no longer exists.',
  invalid: 'The request was not accepted.',
  unavailable: 'The service is unavailable. Try again shortly.',
  network: 'Cannot reach the service. Check your connection.',
};

const BY_CODE: Partial<Record<NonNullable<Problem['code']>, UiErrorKind>> = {
  ILLEGAL_TRANSITION: 'changed',
  CONCURRENT_UPDATE: 'changed',
  PUBLICATION_CONFLICT: 'changed',
  SEPARATION_OF_DUTIES: 'separationOfDuties',
  FEATURE_DISABLED: 'featureDisabled',
  NOT_OPERATOR: 'forbidden',
  MISSING_ROLE: 'forbidden',
  DRAFT_NOT_FOUND: 'notFound',
  PROPOSAL_NOT_FOUND: 'notFound',
  INVALID_REQUEST: 'invalid',
  UNAVAILABLE: 'unavailable',
};

/**
 * Maps a failed call to a fixed message. The problem code decides first; an unknown code (an API a release ahead or
 * behind) falls back to the status.
 */
export function toUiError(error: unknown): UiError {
  if (!(error instanceof HttpErrorResponse)) {
    return ui('unavailable');
  }
  const code = problemCode(error.error);
  const byCode =
    code !== undefined && Object.hasOwn(BY_CODE, code) ? BY_CODE[code as NonNullable<Problem['code']>] : undefined;
  return ui(byCode ?? byStatus(error.status));
}

/** The conflict message after the item was reloaded: names the state the server holds now (spec section 6). */
export function changedMessage(now: string): string {
  return `${MESSAGES.changed} It is now ${now}.`;
}

function problemCode(body: unknown): string | undefined {
  if (typeof body !== 'object' || body === null) {
    return undefined;
  }
  const code = (body as Record<string, unknown>)['code'];
  return typeof code === 'string' ? code : undefined;
}

function byStatus(status: number): UiErrorKind {
  if (status === 0) return 'network';
  if (status === 401) return 'signedOut';
  if (status === 403) return 'forbidden';
  if (status === 404) return 'notFound';
  if (status === 409) return 'changed';
  if (status >= 400 && status < 500) return 'invalid';
  return 'unavailable';
}

function ui(kind: UiErrorKind): UiError {
  return { kind, message: MESSAGES[kind] };
}
```

- [ ] **Step 4: Run the tests and checks**

Run: `npm --prefix web test`, then `npm --prefix web run lint`, then `npm --prefix web run api:check`.
Expected: 22 tests in 6 files pass; lint is clean; "Generated API types match admin-catalog.yaml."

- [ ] **Step 5: Commit**

```bash
git add web/src/app/core/api/comply-api.ts
git add web/src/app/core/api/comply-api.spec.ts
git add web/src/app/core/errors/ui-error.ts
git add web/src/app/core/errors/ui-error.spec.ts
git commit -m "Add the draft and proposal reads, the accept and reject commands, and the conflict message"
```

---

### Task 4: Shared UI and the proposal view helpers

**Files:**
- Create: `web/src/app/shared/ui/labels.ts`
- Create: `web/src/app/shared/ui/decision-history.ts`
- Create: `web/src/app/shared/data/paged-list.ts`
- Create: `web/src/app/shared/data/paged-list.spec.ts`
- Create: `web/src/app/features/proposals/rule-proposal.ts`
- Create: `web/src/app/features/proposals/rule-proposal.spec.ts`
- Create: `web/src/app/features/proposals/predicate-view.ts`
- Create: `web/src/app/features/proposals/predicate-view.spec.ts`
- Create: `web/src/app/features/proposals/predicate-tree.ts`
- Create: `web/src/app/features/proposals/queue-filter.ts`
- Create: `web/src/app/features/proposals/queue-filter.spec.ts`
- Modify: `web/src/styles.scss`

**Interfaces:**
- Consumes: Task 3 `ProposalStatus`, `RejectReason`, `toUiError`, `UiError`; the generated `CitedUnit`, `Decision`, `DraftSummary`, `ProposalCounts`, `ProposalFinding`.
- Produces:
  - `labels.ts`:
    - `type DraftState`, `type FindingCode`;
    - `PROPOSAL_STATUS_LABELS: Record<ProposalStatus, string>`, `DRAFT_STATE_LABELS: Record<DraftState, string>`, `FINDING_LABELS: Record<FindingCode, string>`;
    - `REJECT_REASONS: readonly {code: RejectReason; label: string}[]`;
    - `actionLabel(action: string): string`, `rejectReasonLabel(code: string): string`.
  - `DecisionHistory` (`app-decision-history`): inputs `decisions: readonly Decision[]` (required) and `caption` (default "Decision history").
  - `PagedList<T>`:
    - `interface Page<T> { readonly items: readonly T[]; readonly nextCursor: string | null }`;
    - `new PagedList<T>(fetch: (cursor: string | undefined) => Observable<Page<T>>)`;
    - signals `items`, `nextCursor`, `loading`, `loaded`, `error`;
    - `start()` and `more()`.
  - `rule-proposal.ts`:
    - `interface RuleProposalView`, `readProposal(document: Record<string, unknown>): RuleProposalView`;
    - `interface UnitText`, `unitText(unit: CitedUnit): UnitText`.
  - `predicate-view.ts`: `interface Segment {text; code}`, `interface PredicateLine {op; segments; children}`, `MAX_DEPTH = 32`, `toPredicateLines(predicate: unknown): PredicateLine`.
  - `PredicateTree` (`app-predicate-tree`): input `predicate: unknown` (required).
  - `queue-filter.ts`: `type QueueFilter`, `interface QueueFilterOption`, `QUEUE_FILTERS`, `toQueueFilter(value: string | undefined): QueueFilter`, `queueStep(event: KeyboardEvent): 1 | -1 | null`.
  - `.visually-hidden` in `styles.scss`, for table captions.

- [ ] **Step 1: Write the failing tests**

Create `web/src/app/shared/data/paged-list.spec.ts`:

```typescript
import { HttpErrorResponse } from '@angular/common/http';
import { Injector, runInInjectionContext } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Subject } from 'rxjs';
import { type Page, PagedList } from './paged-list';

describe('PagedList', () => {
  function create(pages: Map<string, Subject<Page<string>>>): PagedList<string> {
    return runInInjectionContext(TestBed.inject(Injector), () => {
      return new PagedList<string>((cursor) => {
        const page = new Subject<Page<string>>();
        pages.set(cursor ?? 'first', page);
        return page;
      });
    });
  }

  it('RGWUX01 appends the next page and stops when there is no cursor', () => {
    const pages = new Map<string, Subject<Page<string>>>();
    const list = create(pages);
    list.start();
    expect(list.loading()).toBe(true);
    pages.get('first')?.next({ items: ['a', 'b'], nextCursor: 'c2' });
    list.more();
    pages.get('c2')?.next({ items: ['c'], nextCursor: null });

    expect(list.items()).toEqual(['a', 'b', 'c']);
    expect(list.nextCursor()).toBeNull();
    expect(list.loaded()).toBe(true);
    expect(list.loading()).toBe(false);
  });

  it('RGWUX01 drops a page still loading when the list starts again', () => {
    const pages = new Map<string, Subject<Page<string>>>();
    const list = create(pages);
    list.start();
    const stale = pages.get('first');
    list.start();
    stale?.next({ items: ['stale'], nextCursor: null });
    expect(stale?.observed).toBe(false);
    pages.get('first')?.next({ items: ['fresh'], nextCursor: null });

    expect(list.items()).toEqual(['fresh']);
  });

  it('RGWUX01 shows a mapped error and keeps what was loaded', () => {
    const pages = new Map<string, Subject<Page<string>>>();
    const list = create(pages);
    list.start();
    pages.get('first')?.next({ items: ['a'], nextCursor: 'c2' });
    list.more();
    pages.get('c2')?.error(new HttpErrorResponse({ status: 503 }));

    expect(list.items()).toEqual(['a']);
    expect(list.error()?.message).toBe('The service is unavailable. Try again shortly.');
    expect(list.loading()).toBe(false);
  });
});
```

Create `web/src/app/features/proposals/rule-proposal.spec.ts`:

```typescript
import { readProposal, unitText } from './rule-proposal';

describe('readProposal', () => {
  it('RGWUX02 reads the facts, ambiguities and both confidences', () => {
    expect(
      readProposal({
        schemaVersion: 'rule-proposal/1',
        predicate: { schemaVersion: 'predicate/1', root: { op: 'fact.exists', fact: 'a.b' } },
        requiredFacts: ['a.b'],
        ambiguities: ['Which plans count is unclear.'],
        confidence: { predicate: 'MEDIUM', citation: 'HIGH' },
      }),
    ).toEqual({
      predicate: { schemaVersion: 'predicate/1', root: { op: 'fact.exists', fact: 'a.b' } },
      requiredFacts: ['a.b'],
      ambiguities: ['Which plans count is unclear.'],
      predicateConfidence: 'MEDIUM',
      citationConfidence: 'HIGH',
    });
  });

  it('RGWUX02 tolerates missing or malformed parts', () => {
    expect(readProposal({ requiredFacts: 'a.b', ambiguities: [1, 'x'], confidence: [] })).toEqual({
      predicate: undefined,
      requiredFacts: [],
      ambiguities: ['x'],
      predicateConfidence: 'not stated',
      citationConfidence: 'not stated',
    });
  });
});

describe('unitText', () => {
  it('RGWUX02 reads eCFR sections, paragraphs and definitions as the normalizer stores them', () => {
    expect(
      unitText({
        locator: 'ecfr:45/164/C/164.308',
        kind: 'SECTION',
        body: { section: '164.308', heading: '§ 164.308 Administrative safeguards.' },
      }),
    ).toEqual({ heading: '§ 164.308 Administrative safeguards.', text: null });
    expect(unitText({ locator: 'ecfr:45/164/C/164.308', kind: 'SECTION', body: { section: '164.308' } })).toEqual({
      heading: '§ 164.308',
      text: null,
    });
    expect(
      unitText({
        locator: 'ecfr:45/164/C/164.308(a)(1)(i)',
        kind: 'REQUIREMENT',
        body: {
          designator: '(i)',
          heading: 'Standard: Security management process.',
          text: 'Standard: Security management process. Implement policies and procedures.',
        },
      }),
    ).toEqual({
      heading: '(i) Standard: Security management process.',
      text: 'Standard: Security management process. Implement policies and procedures.',
    });
    expect(
      unitText({ locator: 'ecfr:45/164/C/164.308(a)(1)', kind: 'REQUIREMENT', body: { designator: '(1)', implicit: true, text: '' } }),
    ).toEqual({ heading: '(1)', text: null });
    expect(
      unitText({
        locator: 'ecfr:45/160/A/160.103(def:Act)',
        kind: 'DEFINITION',
        body: { heading: 'Act', term: 'Act', text: 'Act means the Social Security Act.' },
      }),
    ).toEqual({ heading: 'Act', text: 'Act means the Social Security Act.' });
  });

  it('RGWUX02 reads NIST controls, parts and parameters, and marks withdrawn controls', () => {
    expect(
      unitText({ locator: 'nist:ac-2', kind: 'CONTROL', body: { id: 'ac-2', title: 'Account Management', withdrawn: false } }),
    ).toEqual({ heading: 'ac-2 Account Management', text: null });
    expect(
      unitText({ locator: 'nist:ac-13', kind: 'CONTROL', body: { id: 'ac-13', title: 'Supervision and Review', withdrawn: true } }),
    ).toEqual({ heading: 'ac-13 Supervision and Review (withdrawn)', text: null });
    expect(
      unitText({
        locator: 'nist:ac-1/ac-1_smt.a',
        kind: 'PART',
        body: { id: 'ac-1_smt.a', name: 'item', prose: 'Develop, document, and disseminate to {{ insert: param, ac-1_prm_1 }}:' },
      }),
    ).toEqual({ heading: 'ac-1_smt.a', text: 'Develop, document, and disseminate to {{ insert: param, ac-1_prm_1 }}:' });
    expect(
      unitText({
        locator: 'nist:ac-1/ac-1_prm_1',
        kind: 'PARAMETER',
        body: { id: 'ac-1_prm_1', label: 'organization-defined personnel or roles' },
      }),
    ).toEqual({ heading: 'ac-1_prm_1', text: 'organization-defined personnel or roles' });
  });

  it('RGWUX02 returns nothing for a unit whose body is not stored', () => {
    expect(unitText({ locator: 'nist:ac-2', kind: null, body: null })).toEqual({ heading: null, text: null });
  });
});
```

Create `web/src/app/features/proposals/predicate-view.spec.ts`:

```typescript
import { MAX_DEPTH, type PredicateLine, toPredicateLines } from './predicate-view';

function words(line: PredicateLine): string {
  return line.segments.map((segment) => segment.text).join('');
}

describe('toPredicateLines', () => {
  it('RGWUX02 reads every predicate/1 operation', () => {
    const root = toPredicateLines({
      schemaVersion: 'predicate/1',
      root: {
        op: 'all',
        of: [
          { op: 'fact.equals', fact: 'entity.is_covered', value: true },
          { op: 'fact.in', fact: 'entity.kind', values: ['plan', 'provider'] },
          { op: 'fact.exists', fact: 'entity.name' },
          { op: 'fact.atLeast', fact: 'entity.staff_count', min: 15 },
          { op: 'scope.includes', locator: 'ecfr:45/164/C/164.308' },
          { op: 'not', of: { op: 'any', of: [{ op: 'fact.exists', fact: 'entity.waiver' }] } },
          { op: 'exception', locator: 'ecfr:45/164/C/164.308(a)(1)(i)', unless: { op: 'fact.exists', fact: 'entity.plan' } },
        ],
      },
    });
    expect(root.op).toBe('all');
    expect(words(root)).toBe('All of:');
    expect(root.children.map(words)).toEqual([
      'entity.is_covered equals true',
      'entity.kind is one of "plan", "provider"',
      'entity.name is present',
      'entity.staff_count is at least 15',
      'Scope includes ecfr:45/164/C/164.308',
      'Not:',
      'Exception at ecfr:45/164/C/164.308(a)(1)(i), unless:',
    ]);
    expect(words(root.children[5].children[0])).toBe('Any of:');
    expect(words(root.children[6].children[0])).toBe('entity.plan is present');
  });

  it('RGWUX02 marks fact names, values and locators as code', () => {
    const line = toPredicateLines({ root: { op: 'fact.equals', fact: 'entity.kind', value: 'plan' } });
    expect(line.segments).toEqual([
      { text: 'entity.kind', code: true },
      { text: ' equals ', code: false },
      { text: '"plan"', code: true },
    ]);
  });

  it('RGWUX02 points to the raw AST for anything it does not recognise, and never throws', () => {
    for (const predicate of [null, 'text', [], {}, { root: null }, { root: { op: 42 } }]) {
      expect(words(toPredicateLines(predicate))).toBe('Not recognised; see the raw AST.');
    }
    expect(toPredicateLines({ root: { op: 'fact.matches', fact: 'x.y' } })).toEqual({
      op: 'fact.matches',
      segments: [{ text: 'Not recognised; see the raw AST.', code: false }],
      children: [],
    });
    expect(words(toPredicateLines({ root: { op: 'all', of: 'nope' } }))).toBe('Not recognised; see the raw AST.');
  });

  it('RGWUX02 stops at the depth cap instead of recursing without end', () => {
    let node: unknown = { op: 'fact.exists', fact: 'a.b' };
    for (let i = 0; i < MAX_DEPTH + 5; i++) {
      node = { op: 'not', of: node };
    }
    let line = toPredicateLines({ root: node });
    let depth = 0;
    while (line.children.length > 0) {
      line = line.children[0];
      depth++;
    }
    expect(depth).toBe(MAX_DEPTH);
    expect(words(line)).toBe('Nested too deeply to show here; see the raw AST.');
  });
});
```

Create `web/src/app/features/proposals/queue-filter.spec.ts`:

```typescript
import { queueStep, toQueueFilter } from './queue-filter';

function key(init: KeyboardEventInit, target?: HTMLElement): KeyboardEvent {
  const event = new KeyboardEvent('keydown', init);
  if (target !== undefined) {
    Object.defineProperty(event, 'target', { value: target });
  }
  return event;
}

describe('queue filter', () => {
  it('RGWUX01 opens on undecided proposals unless a known status is asked for', () => {
    expect(toQueueFilter(undefined)).toBe('AI_PROPOSED');
    expect(toQueueFilter('confidence')).toBe('AI_PROPOSED');
    expect(toQueueFilter('VERIFIER_FAILED')).toBe('VERIFIER_FAILED');
    expect(toQueueFilter('all')).toBe('all');
  });

  it('RGWUX01 moves with j and k only, never with modifiers or while typing', () => {
    expect(queueStep(key({ key: 'j' }))).toBe(1);
    expect(queueStep(key({ key: 'k' }))).toBe(-1);
    expect(queueStep(key({ key: 'a' }))).toBeNull();
    expect(queueStep(key({ key: 'Enter' }))).toBeNull();
    for (const modifier of ['altKey', 'ctrlKey', 'metaKey', 'shiftKey']) {
      expect(queueStep(key({ key: 'j', [modifier]: true }))).toBeNull();
    }
    expect(queueStep(key({ key: 'j' }, document.createElement('input')))).toBeNull();
    expect(queueStep(key({ key: 'k' }, document.createElement('textarea')))).toBeNull();
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. The four new spec files cannot resolve `./paged-list`, `./rule-proposal`, `./predicate-view` and `./queue-filter`.

- [ ] **Step 3: Implement the shared UI**

Create `web/src/app/shared/ui/labels.ts`:

```typescript
// implements: RGW-UX-01, RGW-UX-02, RGW-UX-03
import type { ProposalStatus, RejectReason } from '../../core/api/comply-api';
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

const ACTION_LABELS: Record<string, string> = {
  VALIDATE: 'Validate draft',
  APPROVE: 'Approve draft',
  REJECT: 'Reject draft',
  PUBLISH: 'Publish draft',
  ACCEPT_PROPOSAL: 'Accept proposal',
  REJECT_PROPOSAL: 'Reject proposal',
};

/** An action this release does not know is shown as its code. */
export function actionLabel(action: string): string {
  return Object.hasOwn(ACTION_LABELS, action) ? ACTION_LABELS[action] : action;
}

export function rejectReasonLabel(code: string): string {
  return REJECT_REASONS.find((reason) => reason.code === code)?.label ?? code;
}
```

Create `web/src/app/shared/ui/decision-history.ts`:

```typescript
// implements: RGW-UX-03
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import type { Decision } from '../../core/api/generated';
import { actionLabel, rejectReasonLabel } from './labels';

/** Recorded decisions as the server returned them, oldest first. Times are shown in UTC. */
@Component({
  selector: 'app-decision-history',
  imports: [DatePipe],
  template: `
    @if (decisions().length === 0) {
      <p>No decisions yet.</p>
    } @else {
      <table>
        <caption class="visually-hidden">{{ caption() }}</caption>
        <thead>
          <tr>
            <th scope="col">When (UTC)</th>
            <th scope="col">Action</th>
            <th scope="col">Outcome</th>
            <th scope="col">By</th>
            <th scope="col">Reason</th>
            <th scope="col">Findings</th>
          </tr>
        </thead>
        <tbody>
          @for (decision of decisions(); track $index) {
            <tr>
              <td>{{ decision.decidedAt | date: 'yyyy-MM-dd HH:mm:ss' : 'UTC' }}</td>
              <td>{{ actionLabel(decision.action) }}</td>
              <td>{{ decision.outcome === 'SUCCEEDED' ? 'Succeeded' : 'Failed' }}</td>
              <td>{{ decision.subjectRef }}</td>
              <td>{{ decision.reason === null ? '' : rejectReasonLabel(decision.reason) }}</td>
              <td>
                @for (finding of decision.findings; track $index) {
                  <code>{{ finding }}</code>{{ $last ? '' : ', ' }}
                }
              </td>
            </tr>
          }
        </tbody>
      </table>
    }
  `,
  styles: `
    table { border-collapse: collapse; }
    th, td { text-align: left; padding: 0.25rem 0.75rem 0.25rem 0; vertical-align: top; }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DecisionHistory {
  readonly decisions = input.required<readonly Decision[]>();
  readonly caption = input('Decision history');
  protected readonly actionLabel = actionLabel;
  protected readonly rejectReasonLabel = rejectReasonLabel;
}
```

Create `web/src/app/shared/data/paged-list.ts`:

```typescript
// implements: RGW-UX-01
import { DestroyRef, inject, signal } from '@angular/core';
import type { Observable, Subscription } from 'rxjs';
import { type UiError, toUiError } from '../../core/errors/ui-error';

export interface Page<T> {
  readonly items: readonly T[];
  readonly nextCursor: string | null;
}

/**
 * A cursor-paged list held in signals, owned by one page. start() replaces the list; more() appends the next page.
 * A newer start() cancels a page still loading, so a quick filter change never mixes two lists. Create it in an
 * injection context (a field initializer); it stops loading when its owner is destroyed.
 */
export class PagedList<T> {
  readonly items = signal<readonly T[]>([]);
  readonly nextCursor = signal<string | null>(null);
  readonly loading = signal(false);
  readonly loaded = signal(false);
  readonly error = signal<UiError | null>(null);
  private pending: Subscription | undefined;

  constructor(private readonly fetch: (cursor: string | undefined) => Observable<Page<T>>) {
    inject(DestroyRef).onDestroy(() => this.pending?.unsubscribe());
  }

  start(): void {
    this.items.set([]);
    this.nextCursor.set(null);
    this.loaded.set(false);
    this.load(undefined);
  }

  more(): void {
    const cursor = this.nextCursor();
    if (cursor !== null && !this.loading()) {
      this.load(cursor);
    }
  }

  private load(cursor: string | undefined): void {
    this.pending?.unsubscribe();
    this.loading.set(true);
    this.error.set(null);
    this.pending = this.fetch(cursor).subscribe({
      next: (page) => {
        this.items.update((items) => [...items, ...page.items]);
        this.nextCursor.set(page.nextCursor);
        this.loaded.set(true);
        this.loading.set(false);
      },
      error: (error: unknown) => {
        this.error.set(toUiError(error));
        this.loading.set(false);
      },
    });
  }
}
```

Replace `web/src/styles.scss` with:

```scss
@use '@angular/material' as mat;

// No web fonts: the CSP allows only this origin, so the theme uses the system font stack.
html {
  color-scheme: light;
  @include mat.theme((
    color: mat.$azure-palette,
    typography: (plain-family: 'system-ui, sans-serif', brand-family: 'system-ui, sans-serif'),
    density: 0,
  ));
}

body {
  margin: 0;
  font-family: system-ui, sans-serif;
  background: var(--mat-sys-surface);
  color: var(--mat-sys-on-surface);
}

// Read by screen readers, not shown.
.visually-hidden {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}
```

- [ ] **Step 4: Implement the proposal view helpers**

Create `web/src/app/features/proposals/rule-proposal.ts`:

```typescript
// implements: RGW-UX-02
import type { CitedUnit } from '../../core/api/generated';

/** The parts of a rule-proposal/1 document the workbench shows. The server validated the document when it was staged. */
export interface RuleProposalView {
  readonly predicate: unknown;
  readonly requiredFacts: readonly string[];
  readonly ambiguities: readonly string[];
  readonly predicateConfidence: string;
  readonly citationConfidence: string;
}

export function readProposal(document: Record<string, unknown>): RuleProposalView {
  const confidence = record(document['confidence']);
  return {
    predicate: document['predicate'],
    requiredFacts: strings(document['requiredFacts']),
    ambiguities: strings(document['ambiguities']),
    predicateConfidence: typeof confidence['predicate'] === 'string' ? confidence['predicate'] : 'not stated',
    citationConfidence: typeof confidence['citation'] === 'string' ? confidence['citation'] : 'not stated',
  };
}

export interface UnitText {
  readonly heading: string | null;
  /** null when the unit has no text of its own (a control or section heading) or its body is not stored. */
  readonly text: string | null;
}

/**
 * The words of one canonical unit (canonical/1), as the normalizer stored them. eCFR part, subpart and section
 * headings already carry their number ("§ 164.308 Administrative safeguards."); paragraphs carry a designator and
 * sometimes a heading or defined term. NIST units carry an id, sometimes a title, and prose. Every value is shown as
 * plain text, including OSCAL parameter markers.
 */
export function unitText(unit: CitedUnit): UnitText {
  if (unit.body === null) {
    return { heading: null, text: null };
  }
  const body = unit.body;
  const value = (key: string): string | null => {
    const found = body[key];
    return typeof found === 'string' && found.length > 0 ? found : null;
  };
  const join = (...parts: (string | null)[]): string | null => {
    const present = parts.filter((part): part is string => part !== null);
    return present.length > 0 ? present.join(' ') : null;
  };
  if (unit.locator.startsWith('ecfr:')) {
    const designator = value('designator');
    const heading =
      designator !== null
        ? join(designator, value('heading') ?? value('term'))
        : (value('heading') ?? join(numbered('§', value('section')) ?? numbered('Subpart', value('subpart')) ?? numbered('Part', value('part'))));
    return { heading, text: value('text') };
  }
  const heading = join(value('id') ?? value('name'), value('title'));
  return {
    heading: heading !== null && body['withdrawn'] === true ? `${heading} (withdrawn)` : heading,
    text: value('prose') ?? (unit.kind === 'PARAMETER' ? value('label') : null),
  };
}

function numbered(label: string, value: string | null): string | null {
  return value === null ? null : `${label} ${value}`;
}

function strings(value: unknown): readonly string[] {
  return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : [];
}

function record(value: unknown): Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Record<string, unknown>) : {};
}
```

Create `web/src/app/features/proposals/predicate-view.ts`:

```typescript
// implements: RGW-UX-02
/** One run of text in a predicate line; code runs are node, fact and locator names shown exactly as stored. */
export interface Segment {
  readonly text: string;
  readonly code: boolean;
}

/** One node of the readable predicate tree. op is the stored operation name, verbatim. */
export interface PredicateLine {
  readonly op: string;
  readonly segments: readonly Segment[];
  readonly children: readonly PredicateLine[];
}

/** Deeper than predicate/1 documents get in practice; past this the raw AST is the only view. */
export const MAX_DEPTH = 32;

const text = (value: string): Segment => ({ text: value, code: false });
const code = (value: string): Segment => ({ text: value, code: true });

/**
 * Turns a predicate/1 document into lines to display. It never throws: anything it does not recognise becomes a line
 * that points to the raw AST, which always shows the document exactly as stored.
 */
export function toPredicateLines(predicate: unknown): PredicateLine {
  if (!isRecord(predicate) || !('root' in predicate)) {
    return unknownNode('?');
  }
  return toLine(predicate['root'], 0);
}

function toLine(node: unknown, depth: number): PredicateLine {
  if (depth >= MAX_DEPTH) {
    return { op: '…', segments: [text('Nested too deeply to show here; see the raw AST.')], children: [] };
  }
  if (!isRecord(node) || typeof node['op'] !== 'string') {
    return unknownNode('?');
  }
  const op = node['op'];
  const fact = typeof node['fact'] === 'string' ? node['fact'] : '?';
  const locator = typeof node['locator'] === 'string' ? node['locator'] : '?';
  const child = (value: unknown) => toLine(value, depth + 1);
  switch (op) {
    case 'all':
    case 'any':
      return Array.isArray(node['of'])
        ? { op, segments: [text(op === 'all' ? 'All of:' : 'Any of:')], children: node['of'].map(child) }
        : unknownNode(op);
    case 'not':
      return { op, segments: [text('Not:')], children: [child(node['of'])] };
    case 'fact.equals':
      return { op, segments: [code(fact), text(' equals '), code(JSON.stringify(node['value']) ?? '?')], children: [] };
    case 'fact.in':
      return Array.isArray(node['values'])
        ? {
            op,
            segments: [code(fact), text(' is one of '), code(node['values'].map((v) => JSON.stringify(v)).join(', '))],
            children: [],
          }
        : unknownNode(op);
    case 'fact.exists':
      return { op, segments: [code(fact), text(' is present')], children: [] };
    case 'fact.atLeast':
      return { op, segments: [code(fact), text(' is at least '), code(String(node['min']))], children: [] };
    case 'scope.includes':
      return { op, segments: [text('Scope includes '), code(locator)], children: [] };
    case 'exception':
      return { op, segments: [text('Exception at '), code(locator), text(', unless:')], children: [child(node['unless'])] };
    default:
      return unknownNode(op);
  }
}

function unknownNode(op: string): PredicateLine {
  return { op, segments: [text('Not recognised; see the raw AST.')], children: [] };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
```

Create `web/src/app/features/proposals/predicate-tree.ts`:

```typescript
// implements: RGW-UX-02
import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { type PredicateLine, toPredicateLines } from './predicate-view';

/** One line and its children, as nested lists. Text reaches the page through interpolation only. */
@Component({
  selector: 'app-predicate-line',
  template: `
    <code class="op">{{ line().op }}</code>
    @for (segment of line().segments; track $index) {
      @if (segment.code) {
        <code>{{ segment.text }}</code>
      } @else {
        <span>{{ segment.text }}</span>
      }
    }
    @if (line().children.length > 0) {
      <ul>
        @for (child of line().children; track $index) {
          <li><app-predicate-line [line]="child" /></li>
        }
      </ul>
    }
  `,
  styles: `
    .op { margin-right: 0.5rem; opacity: 0.7; }
    ul { margin: 0.25rem 0; padding-left: 1.5rem; }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PredicateLineView {
  readonly line = input.required<PredicateLine>();
}

@Component({
  selector: 'app-predicate-tree',
  imports: [PredicateLineView],
  template: `
    <ul class="tree" aria-label="Predicate">
      <li><app-predicate-line [line]="root()" /></li>
    </ul>
  `,
  styles: `
    .tree { margin: 0; padding-left: 0; list-style: none; }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class PredicateTree {
  readonly predicate = input.required<unknown>();
  protected readonly root = computed(() => toPredicateLines(this.predicate()));
}
```

Create `web/src/app/features/proposals/queue-filter.ts`:

```typescript
// implements: RGW-UX-01
import type { ProposalStatus } from '../../core/api/comply-api';
import type { ProposalCounts } from '../../core/api/generated';

/** A queue filter: one proposal status, or every status. */
export type QueueFilter = ProposalStatus | 'all';

export interface QueueFilterOption {
  readonly value: QueueFilter;
  readonly label: string;
  /** The draft's count for this filter, or null for "all", which has no single count. */
  readonly count: (counts: ProposalCounts) => number | null;
}

/** Undecided first: the queue opens on what is waiting for a reviewer (spec section 6). */
export const QUEUE_FILTERS: readonly QueueFilterOption[] = [
  { value: 'AI_PROPOSED', label: 'Awaiting review', count: (c) => c.aiProposed },
  { value: 'VERIFIER_FAILED', label: 'Verifier failed', count: (c) => c.verifierFailed },
  { value: 'ACCEPTED', label: 'Accepted', count: (c) => c.accepted },
  { value: 'REJECTED', label: 'Rejected', count: (c) => c.rejected },
  { value: 'all', label: 'All', count: () => null },
];

/** Reads the status query parameter; a missing or unknown value opens the default, undecided view. */
export function toQueueFilter(value: string | undefined): QueueFilter {
  return QUEUE_FILTERS.find((filter) => filter.value === value)?.value ?? 'AI_PROPOSED';
}

/** j moves down and k moves up; null when the key is not a queue key or another key is held with it. */
export function queueStep(event: KeyboardEvent): 1 | -1 | null {
  if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey || isTyping(event.target)) {
    return null;
  }
  return event.key === 'j' ? 1 : event.key === 'k' ? -1 : null;
}

function isTyping(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) {
    return false;
  }
  return target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName);
}
```

- [ ] **Step 5: Run the tests and lint**

Run: `npm --prefix web test`, then `npm --prefix web run lint`.
Expected: 36 tests in 10 files pass; lint is clean.

- [ ] **Step 6: Commit**

```bash
git add web/src/app/shared/ui/labels.ts
git add web/src/app/shared/ui/decision-history.ts
git add web/src/app/shared/data/paged-list.ts
git add web/src/app/shared/data/paged-list.spec.ts
git add web/src/app/features/proposals/rule-proposal.ts
git add web/src/app/features/proposals/rule-proposal.spec.ts
git add web/src/app/features/proposals/predicate-view.ts
git add web/src/app/features/proposals/predicate-view.spec.ts
git add web/src/app/features/proposals/predicate-tree.ts
git add web/src/app/features/proposals/queue-filter.ts
git add web/src/app/features/proposals/queue-filter.spec.ts
git add web/src/styles.scss
git commit -m "Add labels, decision history, paged lists and the proposal view helpers"
```

---

### Task 5: The review store and the workbench

**Files:**
- Create: `web/src/app/features/proposals/review-store.ts`
- Create: `web/src/app/features/proposals/review-store.spec.ts`
- Create: `web/src/app/features/proposals/workbench-page.ts`
- Create: `web/src/app/features/proposals/workbench-page.html`
- Create: `web/src/app/features/proposals/workbench-page.spec.ts`
- Create: `web/src/app/features/proposals/proposals.scss`

**Interfaces:**
- Consumes:
  - Task 3 `ComplyApi`, `RejectReason`, `changedMessage`;
  - Task 4 `labels.ts`, `DecisionHistory`, `PredicateTree`, `readProposal`, `unitText`;
  - RGW-2 `AuthService.me`.
- Produces:
  - `type ReviewCommand = {kind: 'accept'} | {kind: 'reject'; reason: RejectReason}`;
  - `interface ReviewResult {ok: boolean; message: string; next?: string | null}`;
  - `ReviewStore` (provided by the workbench):
    - signals `draft`, `proposal`, `loadError`, `busy`, `result`;
    - `open(draftId, proposalId): Promise<void>`;
    - `decide(command: ReviewCommand): Promise<void>`.
  - `WorkbenchPage` (`app-workbench-page`), inputs `draftId` and `proposalId`. Task 6 routes to it.
  - `proposals.scss`, which Task 6's `QueuePage` also uses.

- [ ] **Step 1: Write the failing tests**

Create `web/src/app/features/proposals/review-store.spec.ts`:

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

Create `web/src/app/features/proposals/workbench-page.spec.ts`:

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

  async function render(status: ProposalDetail['status'], state: DraftSummary['state'] = 'DRAFT_AI_PROPOSED') {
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
    backend.expectOne(`${DRAFT}/ai-proposals/p-1`).flush(proposal(status));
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

  it('RGWUX02 keeps accept disabled until the source text is opened', async () => {
    await render('AI_PROPOSED');
    expect(button('Accept proposal')?.disabled).toBe(true);
    expect(text()).toContain('Open the source text before accepting.');

    const toggle = button('Show source text');
    expect(toggle?.getAttribute('aria-expanded')).toBe('false');
    toggle?.click();
    await fixture.whenStable();

    expect(button('Hide source text')?.getAttribute('aria-expanded')).toBe('true');
    expect(button('Accept proposal')?.disabled).toBe(false);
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
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. The two new spec files cannot resolve `./review-store` and `./workbench-page`.

- [ ] **Step 3: Implement the store**

Create `web/src/app/features/proposals/review-store.ts`:

```typescript
// implements: RGW-UX-02, RGW-UX-03
import { Injectable, inject, signal } from '@angular/core';
import { type Observable, firstValueFrom, forkJoin } from 'rxjs';
import { ComplyApi, type RejectReason } from '../../core/api/comply-api';
import type { DraftDetail, ProposalDetail } from '../../core/api/generated';
import { type UiError, changedMessage, toUiError } from '../../core/errors/ui-error';
import { DRAFT_STATE_LABELS, PROPOSAL_STATUS_LABELS } from '../../shared/ui/labels';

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
    return changedMessage(
      `${PROPOSAL_STATUS_LABELS[proposal.status]} (draft: ${DRAFT_STATE_LABELS[draft.draft.state]})`,
    );
  }
}
```

- [ ] **Step 4: Implement the workbench**

Create `web/src/app/features/proposals/workbench-page.ts`:

```typescript
// implements: RGW-UX-02, RGW-UX-03
import { DatePipe, JsonPipe } from '@angular/common';
import {
  ChangeDetectionStrategy,
  Component,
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
import { DRAFT_STATE_LABELS, FINDING_LABELS, PROPOSAL_STATUS_LABELS, REJECT_REASONS } from '../../shared/ui/labels';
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
  /** From the route (:draftId and :proposalId). */
  readonly draftId = input.required<string>();
  readonly proposalId = input.required<string>();

  protected readonly sourceOpen = signal(false);
  protected readonly rawOpen = signal(false);
  protected readonly reason = signal<RejectReason | null>(null);
  private readonly resultRegion = viewChild<ElementRef<HTMLElement>>('result');

  protected readonly view = computed(() => {
    const proposal = this.store.proposal();
    return proposal === null ? null : readProposal(proposal.proposal);
  });
  protected readonly units = computed(() =>
    (this.store.proposal()?.citedUnits ?? []).map((unit) => ({ unit, text: unitText(unit) })),
  );
  /** Only a reviewer can decide, and only while the draft is still collecting AI proposals. */
  private readonly canDecide = computed(
    () =>
      (this.auth.me()?.roles.includes('CATALOG_REVIEWER') ?? false) &&
      this.store.draft()?.draft.state === 'DRAFT_AI_PROPOSED',
  );
  protected readonly showAccept = computed(() => this.canDecide() && this.store.proposal()?.status === 'AI_PROPOSED');
  protected readonly showReject = computed(() => {
    const status = this.store.proposal()?.status;
    return this.canDecide() && (status === 'AI_PROPOSED' || status === 'VERIFIER_FAILED');
  });

  protected readonly statusLabels = PROPOSAL_STATUS_LABELS;
  protected readonly draftStateLabels = DRAFT_STATE_LABELS;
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
      });
    });
  }

  protected accept(): void {
    void this.run({ kind: 'accept' });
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
    afterNextRender(() => this.resultRegion()?.nativeElement.focus(), { injector: this.injector });
  }
}
```

Create `web/src/app/features/proposals/workbench-page.html`:

```html
<p>
  <a [routerLink]="['/drafts', draftId(), 'proposals']">Back to the proposals</a>
</p>
<h1>Review proposal</h1>

@if (store.loadError(); as error) {
  <p class="error" role="alert">{{ error.message }}</p>
}

@if (store.proposal(); as proposal) {
  @if (store.draft(); as detail) {
    <p class="context">
      <code>{{ proposal.unitLocator }}</code> · {{ statusLabels[proposal.status] }} · draft of {{ detail.draft.sourceId }},
      {{ draftStateLabels[detail.draft.state] }}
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
          @for (entry of units(); track entry.unit.locator; let first = $first) {
            @if (first) {
              <h3>This unit</h3>
            } @else if ($index === 1) {
              <h3>Supporting units</h3>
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
        <p>No decision can be made here: {{ statusLabels[proposal.status] }}, draft {{ draftStateLabels[detail.draft.state] }}.</p>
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

Create `web/src/app/features/proposals/proposals.scss`:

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

.filters {
  display: flex;
  flex-wrap: wrap;
  gap: 1rem;
  padding: 0;
  list-style: none;
}

.filters a[aria-current='page'] {
  font-weight: 700;
  text-decoration: none;
}

.context,
.hint {
  opacity: 0.8;
}

.error {
  color: var(--mat-sys-error);
}

.panels {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 2rem;
}

@media (max-width: 960px) {
  .panels {
    grid-template-columns: 1fr;
  }
}

.unit-text {
  white-space: pre-wrap;
}

.banner {
  border-left: 4px solid var(--mat-sys-error);
  padding: 0.5rem 1rem;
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

pre {
  overflow-x: auto;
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
```

- [ ] **Step 5: Run the tests and lint**

Run: `npm --prefix web test`, then `npm --prefix web run lint`, then `npm --prefix web run lint:rules`.
Expected: 45 tests in 12 files pass; lint is clean; "Lint rules reject all 9 raw-HTML sinks in lint-fixtures."

- [ ] **Step 6: Commit**

```bash
git add web/src/app/features/proposals/review-store.ts
git add web/src/app/features/proposals/review-store.spec.ts
git add web/src/app/features/proposals/workbench-page.ts
git add web/src/app/features/proposals/workbench-page.html
git add web/src/app/features/proposals/workbench-page.spec.ts
git add web/src/app/features/proposals/proposals.scss
git commit -m "Add the review workbench: source beside the proposal, accept and reject through the server"
```

---

### Task 6: Drafts list, draft detail, proposal queue and routes

**Files:**
- Create: `web/src/app/features/drafts/drafts-page.ts`
- Create: `web/src/app/features/drafts/drafts-page.html`
- Create: `web/src/app/features/drafts/draft-page.ts`
- Create: `web/src/app/features/drafts/draft-page.html`
- Create: `web/src/app/features/drafts/drafts.scss`
- Create: `web/src/app/features/proposals/queue-page.ts`
- Create: `web/src/app/features/proposals/queue-page.html`
- Modify: `web/src/app/app.routes.ts`
- Modify: `web/src/app/app.config.ts`
- Delete: `web/src/app/features/home/home-page.ts`

**Interfaces:**
- Consumes:
  - Task 3 `ComplyApi`;
  - Task 4 `PagedList`, `DecisionHistory`, `DRAFT_STATE_LABELS`, `PROPOSAL_STATUS_LABELS`, `QUEUE_FILTERS`, `queueStep`, `toQueueFilter`;
  - Task 5 `WorkbenchPage`, `proposals.scss`;
  - RGW-2 `SignInPage`, `signedInGuard`, `toUiError`.
- Produces:
  - `DraftsPage`, `DraftPage` (input `draftId`) and `QueuePage` (inputs `draftId` and `status`);
  - the route table of the Fixed values;
  - `withComponentInputBinding()` in `appConfig`.

This task has no new unit tests: the Playwright journey in Task 7 covers these pages (D12). Removing the home page breaks the RGW-2 sign-in Playwright tests until Task 7 updates them; Playwright does not run until Task 7.

- [ ] **Step 1: Implement the drafts pages**

Create `web/src/app/features/drafts/drafts-page.ts`:

```typescript
// implements: RGW-UX-01
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import type { DraftSummary } from '../../core/api/generated';
import { PagedList } from '../../shared/data/paged-list';
import { DRAFT_STATE_LABELS } from '../../shared/ui/labels';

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
  protected readonly stateLabels = DRAFT_STATE_LABELS;

  constructor() {
    this.drafts.start();
  }
}
```

Create `web/src/app/features/drafts/drafts-page.html`:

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
          <td>{{ stateLabels[draft.state] }}</td>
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

Create `web/src/app/features/drafts/draft-page.ts`:

```typescript
// implements: RGW-UX-01
import { DatePipe } from '@angular/common';
import { ChangeDetectionStrategy, Component, computed, inject, input } from '@angular/core';
import { rxResource } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { ComplyApi } from '../../core/api/comply-api';
import { toUiError } from '../../core/errors/ui-error';
import { DecisionHistory } from '../../shared/ui/decision-history';
import { DRAFT_STATE_LABELS } from '../../shared/ui/labels';

/** One draft: what it is, its latest validation, its proposals by status and its decision history. Read-only here. */
@Component({
  selector: 'app-draft-page',
  imports: [DatePipe, DecisionHistory, RouterLink],
  templateUrl: './draft-page.html',
  styleUrl: './drafts.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class DraftPage {
  private readonly api = inject(ComplyApi);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();

  protected readonly detail = rxResource({
    params: () => this.draftId(),
    stream: ({ params }) => this.api.getDraft(params),
  });
  protected readonly error = computed(() => (this.detail.status() === 'error' ? toUiError(this.detail.error()) : null));
  protected readonly stateLabels = DRAFT_STATE_LABELS;
}
```

Create `web/src/app/features/drafts/draft-page.html`:

```html
<p><a routerLink="/drafts">All drafts</a></p>
@if (error(); as error) {
  <h1>Draft</h1>
  <p class="error" role="alert">{{ error.message }}</p>
} @else if (detail.value(); as detail) {
  <h1>Draft of {{ detail.draft.sourceId }}</h1>
  <dl>
    <dt>State</dt>
    <dd>{{ stateLabels[detail.draft.state] }}</dd>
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
          <li><code>{{ finding }}</code></li>
        }
      </ul>
    }
  } @else {
    <p>Not validated yet.</p>
  }

  <h2>Decision history</h2>
  <app-decision-history [decisions]="detail.history" caption="Draft decision history" />
} @else {
  <h1>Draft</h1>
  <p role="status">Loading…</p>
}
```

Create `web/src/app/features/drafts/drafts.scss`:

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
```

- [ ] **Step 2: Implement the queue**

Create `web/src/app/features/proposals/queue-page.ts`:

```typescript
// implements: RGW-UX-01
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
import type { ProposalSummary } from '../../core/api/generated';
import { PagedList } from '../../shared/data/paged-list';
import { PROPOSAL_STATUS_LABELS } from '../../shared/ui/labels';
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
  host: { '(document:keydown)': 'onKey($event)' },
})
export class QueuePage {
  private readonly api = inject(ComplyApi);
  /** From the route (:draftId). */
  readonly draftId = input.required<string>();
  /** From the query string (?status=); undefined opens the undecided view. */
  readonly status = input<string>();

  protected readonly filter = computed(() => toQueueFilter(this.status()));
  protected readonly filters = QUEUE_FILTERS;
  protected readonly statusLabels = PROPOSAL_STATUS_LABELS;
  protected readonly draft = rxResource({
    params: () => this.draftId(),
    stream: ({ params }) => this.api.getDraft(params),
  });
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

  protected onKey(event: KeyboardEvent): void {
    const step = queueStep(event);
    const links = this.rowLinks().map((ref) => ref.nativeElement);
    if (step === null || links.length === 0) {
      return;
    }
    event.preventDefault();
    const current = links.findIndex((link) => link === document.activeElement);
    const next = current === -1 ? 0 : Math.min(Math.max(current + step, 0), links.length - 1);
    links[next].focus();
  }
}
```

Create `web/src/app/features/proposals/queue-page.html`:

```html
<p><a [routerLink]="['/drafts', draftId()]">Back to the draft</a></p>
<h1>AI proposals</h1>
@if (draft.value(); as detail) {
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
          @if (draft.value(); as detail) {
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

<p class="hint">Press j and k to move between proposals; Enter opens one.</p>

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
          <td>{{ statusLabels[item.status] }}</td>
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

- [ ] **Step 3: Wire the routes and remove the home page**

Replace `web/src/app/app.routes.ts` with:

```typescript
// implements: RGW-WEB-02, RGW-UX-01
import type { Routes } from '@angular/router';
import { SignInPage } from './core/auth/sign-in-page';
import { signedInGuard } from './core/auth/signed-in.guard';

/** Every page but sign-in needs a session; feature pages load on first visit. */
export const routes: Routes = [
  { path: 'sign-in', component: SignInPage, title: 'Sign in · Comply' },
  {
    path: '',
    canActivate: [signedInGuard],
    children: [
      { path: '', pathMatch: 'full', redirectTo: 'drafts' },
      {
        path: 'drafts',
        title: 'Drafts · Comply',
        loadComponent: () => import('./features/drafts/drafts-page').then((m) => m.DraftsPage),
      },
      {
        path: 'drafts/:draftId',
        title: 'Draft · Comply',
        loadComponent: () => import('./features/drafts/draft-page').then((m) => m.DraftPage),
      },
      {
        path: 'drafts/:draftId/proposals',
        title: 'Proposals · Comply',
        loadComponent: () => import('./features/proposals/queue-page').then((m) => m.QueuePage),
      },
      {
        path: 'drafts/:draftId/proposals/:proposalId',
        title: 'Review proposal · Comply',
        loadComponent: () => import('./features/proposals/workbench-page').then((m) => m.WorkbenchPage),
      },
    ],
  },
  { path: '**', redirectTo: '' },
];
```

Replace `web/src/app/app.config.ts` with:

```typescript
// implements: RGW-WEB-02
import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { type ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter, withComponentInputBinding } from '@angular/router';
import { routes } from './app.routes';
import { authInterceptor } from './core/auth/auth.interceptor';
import { FirebaseIdentityClient } from './core/auth/firebase-identity-client';
import { IDENTITY_CLIENT } from './core/auth/identity-client';
import { APP_CONFIG, type AppConfig } from './core/config/app-config';

export function appConfig(config: AppConfig): ApplicationConfig {
  return {
    providers: [
      provideBrowserGlobalErrorListeners(),
      provideRouter(routes, withComponentInputBinding()),
      provideHttpClient(withFetch(), withInterceptors([authInterceptor])),
      { provide: APP_CONFIG, useValue: config },
      { provide: IDENTITY_CLIENT, useFactory: () => new FirebaseIdentityClient(config) },
    ],
  };
}
```

Then run `git rm web/src/app/features/home/home-page.ts`.

- [ ] **Step 4: Run the checks and the build**

Run, in order: `npm --prefix web test`, `npm --prefix web run lint`, `npm --prefix web run build`.
Expected:
- 45 tests in 12 files pass, and lint is clean.
- The build succeeds with no budget warning. The initial total is near 600 kB raw, and the lazy chunks include `drafts-page`, `draft-page`, `queue-page` and `workbench-page`. Record the build's size table in the task report.

- [ ] **Step 5: Commit**

```bash
git add web/src/app/features/drafts/drafts-page.ts
git add web/src/app/features/drafts/drafts-page.html
git add web/src/app/features/drafts/draft-page.ts
git add web/src/app/features/drafts/draft-page.html
git add web/src/app/features/drafts/drafts.scss
git add web/src/app/features/proposals/queue-page.ts
git add web/src/app/features/proposals/queue-page.html
git add web/src/app/app.routes.ts
git add web/src/app/app.config.ts
git commit -m "Add the drafts list, draft detail and proposal queue behind lazy routes"
```

`git rm` already staged the home page deletion; the commit includes it.

---

### Task 7: Lazy-chunk caching and the Playwright review journey

**Files:**
- Modify: `web/e2e/headers.spec.ts`
- Modify: `web/nginx/default.conf.template`
- Modify: `web/e2e/fakes.ts`
- Modify: `web/e2e/sign-in.spec.ts`
- Create: `web/e2e/review.spec.ts`

**Interfaces:**
- Consumes: Task 2's fixture, and the pages from Tasks 5 and 6.
- Produces:
  - `installFakes(page, meStatuses = [200], options: FakeOptions = {}): Promise<Fakes>`, with:
    - `FakeOptions {catalog?, roles?, concurrentUpdateOn?, proposalsDisabled?, holdCommands?}`;
    - `Fakes {apiAuthorizations, meAuthorizations, commands, refreshCount(), releaseCommands()}`.
  - `signIn(page, path = '/')`, `watchCspViolations(page)`, `fakeIdToken(generation)`, `API`, `TENANT` (unchanged names).

- [ ] **Step 1: Write the failing header tests**

Replace `web/e2e/headers.spec.ts` with:

```typescript
import { type APIResponse, expect, test } from '@playwright/test';

const CSP = new RegExp(
  "^default-src 'self'; style-src 'self' 'nonce-([0-9a-f]{32})'; connect-src 'self' http://localhost:9 " +
    "https://identitytoolkit\\.googleapis\\.com https://securetoken\\.googleapis\\.com; frame-ancestors 'none'; " +
    "base-uri 'self'; form-action 'self'; object-src 'none'$",
);

function expectSecurityHeaders(response: APIResponse): void {
  const headers = response.headers();
  expect(headers['content-security-policy']).toMatch(CSP);
  expect(headers['x-content-type-options']).toBe('nosniff');
  expect(headers['referrer-policy']).toBe('no-referrer');
  expect(headers['server']).toBe('nginx');
}

test('RGWWEB03 the app shell and app routes are no-cache with security headers', async ({ request }) => {
  for (const path of ['/', '/index.html', '/sign-in', '/drafts/123']) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(200);
    expect(response.headers()['cache-control'], path).toBe('no-cache');
    expect(await response.text(), path).toContain('<app-root ');
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 hashed build output is immutable and index.html has no inline script', async ({ request }) => {
  const html = await (await request.get('/')).text();
  expect(html).not.toMatch(/<script(?![^>]*\bsrc=)[^>]*>/);
  expect(html).not.toMatch(/\son[a-z]+=/i);
  const assets = [...html.matchAll(/(?:src|href)="([A-Za-z0-9_-]+-[A-Z0-9]{8}\.(?:js|css))"/g)].map((m) => m[1]);
  expect(assets.length).toBeGreaterThanOrEqual(2);
  for (const asset of assets) {
    const response = await request.get(`/${asset}`);
    expect(response.status(), asset).toBe(200);
    expect(response.headers()['cache-control'], asset).toBe('public, max-age=31536000, immutable');
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 lazy-loaded chunks are immutable too', async ({ request }) => {
  const html = await (await request.get('/')).text();
  const main = /src="(main-[A-Z0-9]{8}\.js)"/.exec(html)?.[1];
  expect(main).toBeDefined();
  const code = await (await request.get(`/${main}`)).text();
  const chunks = [...new Set([...code.matchAll(/chunk-[A-Za-z0-9_-]{8}\.js/g)].map((m) => m[0]))];
  expect(chunks.length).toBeGreaterThanOrEqual(4);
  for (const chunk of chunks) {
    const response = await request.get(`/${chunk}`);
    expect(response.status(), chunk).toBe(200);
    expect(response.headers()['cache-control'], chunk).toBe('public, max-age=31536000, immutable');
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 config.json comes from the environment and is never cached', async ({ request }) => {
  const response = await request.get('/config.json');
  expect(response.headers()['cache-control']).toBe('no-store');
  expect(response.headers()['content-type']).toContain('application/json');
  expect(await response.json()).toEqual({
    apiOrigin: 'http://localhost:9',
    firebaseApiKey: 'fake-api-key',
    operatorTenantId: 'operators-e2e',
  });
  expectSecurityHeaders(response);
});

test('RGWWEB03 missing files are 404, not the app shell', async ({ request }) => {
  const cacheByPath: Record<string, string> = {
    '/missing-ABCDEFGH.js': 'no-store',
    '/chunk-abcdEF_h.js': 'no-store',
    '/missing.png': 'no-cache',
    '/.env': 'no-cache',
  };
  for (const [path, cacheControl] of Object.entries(cacheByPath)) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(404);
    expect(response.headers()['cache-control'], path).toBe(cacheControl);
    expectSecurityHeaders(response);
  }
});

test('RGWWEB03 nginx error pages carry the security headers', async ({ request }) => {
  const response = await request.get('/', { headers: { 'x-oversize': 'a'.repeat(16 * 1024) } });
  expect(response.status()).toBe(400);
  expectSecurityHeaders(response);
});

test('RGWWEB03 each app shell response carries a fresh style nonce that matches its CSP', async ({ request }) => {
  const nonces: string[] = [];
  for (const path of ['/', '/sign-in']) {
    const response = await request.get(path);
    const fromHeader = CSP.exec(response.headers()['content-security-policy'] ?? '')?.[1];
    const fromBody = /ngCspNonce="([0-9a-f]{32})"/i.exec(await response.text())?.[1];
    expect(fromHeader, path).toBeDefined();
    expect(fromBody, path).toBe(fromHeader);
    expect(await response.text(), path).not.toContain('COMPLY_CSP_NONCE');
    nonces.push(fromHeader as string);
  }
  expect(nonces[0]).not.toBe(nonces[1]);
});
```

- [ ] **Step 2: Run them against the current nginx config to see them fail**

Run: `npm --prefix web run e2e:image`, then `npm --prefix web run e2e -- headers.spec.ts` (both with `DOCKER_HOST` as in Build commands, sandbox off).
Expected: FAIL. The test `RGWWEB03 lazy-loaded chunks are immutable too` fails because the chunks are served `no-cache`. The test `RGWWEB03 missing files are 404, not the app shell` fails on `/chunk-abcdEF_h.js`: it gets `no-cache`, and the test expects `no-store`.

- [ ] **Step 3: Widen the hashed-asset pattern**

Replace `web/nginx/default.conf.template` with:

```nginx
# implements: RGW-WEB-03
# Rendered by the image's envsubst step at start; only ${COMPLY_*} names are substituted (NGINX_ENVSUBST_FILTER).
# Hashed assets are immutable only when served; an error for an unknown hashed name must not be cached for a year.
map $status $comply_asset_cache {
    200 "public, max-age=31536000, immutable";
    304 "public, max-age=31536000, immutable";
    default "no-store";
}

server {
    listen 8080;
    server_name _;
    server_tokens off;
    root /usr/share/nginx/html;
    # Reaches responses nginx makes itself (400 for an oversized header, a bad request line); locations include it too.
    include /etc/nginx/conf.d/security-headers.inc;

    location = /config.json {
        include /etc/nginx/conf.d/security-headers.inc;
        add_header Cache-Control "no-store" always;
        default_type application/json;
        return 200 '{"apiOrigin":"${COMPLY_API_ORIGIN}","firebaseApiKey":"${COMPLY_FIREBASE_API_KEY}","operatorTenantId":"${COMPLY_OPERATOR_TENANT_ID}"}';
    }

    # Every app route ends here. Angular puts the per-response nonce on the <style> elements it injects, which the CSP
    # header (same $request_id) allows; no 'unsafe-inline'.
    location = /index.html {
        include /etc/nginx/conf.d/security-headers.inc;
        add_header Cache-Control "no-cache" always;
        sub_filter_once off;
        sub_filter 'COMPLY_CSP_NONCE' '$request_id';
    }

    # Build output named <name>-<8-character hash>.js|.css (outputHashing all) never changes. Entry files use upper case
    # and digits (main-YHQSMEII.js); lazy chunks use the base64url alphabet (chunk-B4IMO66_.js).
    location ~ "^/[A-Za-z0-9_-]+-[A-Za-z0-9_-]{8}\.(js|css)$" {
        include /etc/nginx/conf.d/security-headers.inc;
        add_header Cache-Control $comply_asset_cache always;
        try_files $uri =404;
    }

    # Any other file name: served if present, else 404 (never the app shell).
    location ~ "\.[A-Za-z0-9]+$" {
        include /etc/nginx/conf.d/security-headers.inc;
        add_header Cache-Control "no-cache" always;
        try_files $uri =404;
    }

    # App routes such as /sign-in fall back to index.html.
    location / {
        include /etc/nginx/conf.d/security-headers.inc;
        add_header Cache-Control "no-cache" always;
        try_files $uri /index.html;
    }
}
```

- [ ] **Step 4: Rebuild and run the header tests**

Run: `npm --prefix web run e2e:image`, then `npm --prefix web run e2e -- headers.spec.ts`.
Expected: 7 passed.

- [ ] **Step 5: Update the fakes and the sign-in tests**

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
  let refreshes = 0;
  let meCalls = 0;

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
    refreshCount: () => refreshes,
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

Replace `web/e2e/sign-in.spec.ts` with:

```typescript
import { expect, test } from '@playwright/test';
import { fakeIdToken, installFakes, signIn, watchCspViolations } from './fakes';

test('RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored', async ({ page }) => {
  const violations = await watchCspViolations(page);
  const consoleText: string[] = [];
  page.on('console', (message) => consoleText.push(message.text()));
  const fakes = await installFakes(page);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  await expect(page.locator('mat-toolbar .who')).toHaveText('operator-1');
  await expect(page.getByText('No drafts yet.')).toBeVisible();
  const bearer = expect.stringMatching(/^Bearer [\w-]+\.[\w-]+\.unsigned$/);
  expect(fakes.meAuthorizations).toEqual([bearer]);
  expect(fakes.apiAuthorizations).toEqual([bearer, bearer]);
  expect(violations).toEqual([]);

  const storage = await page.evaluate(async () => ({
    local: window.localStorage.length,
    session: window.sessionStorage.length,
    databases: (await indexedDB.databases()).map((database) => database.name),
  }));
  expect(storage.local).toBe(0);
  expect(storage.session).toBe(0);
  expect(storage.databases).not.toContain('firebaseLocalStorageDb');
  // Only Firebase's heartbeat database may exist; it holds no token.
  console.info(`IndexedDB names seen: ${JSON.stringify(storage.databases)}`);
  for (const name of storage.databases) {
    expect(['firebase-heartbeat-database'], `unexpected IndexedDB ${name}`).toContain(name);
  }
  expect(await page.context().cookies()).toEqual([]);
  const token = fakeIdToken(0).split('.')[0]; // the shared JWT header; every fake token starts with it
  expect(token).toMatch(/^eyJ/);
  expect(page.url()).not.toContain(token);
  expect(consoleText.filter((text) => text.includes(token))).toEqual([]);
});

test('RGWWEB02 the skip link moves focus to main without leaving the page', async ({ page }) => {
  await installFakes(page);
  await page.goto('/');
  await expect(page).toHaveURL(/\/sign-in/);
  const before = page.url();
  await page.getByRole('link', { name: 'Skip to content' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('main')).toBeFocused();
  expect(page.url()).toBe(before);
});

test('RGWWEB02 a reload ends the session', async ({ page }) => {
  await installFakes(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();

  await page.reload();

  await expect(page).toHaveURL(/\/sign-in\?returnUrl=%2Fdrafts$/);
});

test('RGWWEB02 a 401 refreshes the token once and retries', async ({ page }) => {
  const fakes = await installFakes(page, [401, 200]);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Drafts' })).toBeVisible();
  expect(fakes.refreshCount()).toBe(1);
  expect(fakes.meAuthorizations).toHaveLength(2);
  expect(fakes.meAuthorizations[0]).not.toBe(fakes.meAuthorizations[1]);
});

test('RGWWEB02 a second 401 keeps the operator on sign-in', async ({ page }) => {
  const fakes = await installFakes(page, [401]);

  await signIn(page);

  await expect(page.getByRole('alert')).toHaveText('Sign-in failed. Check your email and password.');
  await expect(page).toHaveURL(/\/sign-in/);
  expect(fakes.refreshCount()).toBe(1);
});

test('RGWWEB02 a non-operator account is refused', async ({ page }) => {
  await installFakes(page, [403]);

  await signIn(page);

  await expect(page.getByRole('alert')).toHaveText('This account cannot use the operator workspace.');
});
```

These are the only assertion changes in this plan (PROC-04). Copy this list into the task report:

- `RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored`:
  - The heading `'Operator workspace'` becomes `'Drafts'`. The home page is gone, and sign-in lands on the drafts list.
  - `getByText('Signed in as operator-1.')` becomes `locator('mat-toolbar .who')` with text `'operator-1'`. That text was on the deleted home page; the toolbar shows the same subject.
  - Added: `'No drafts yet.'` is visible.
  - `apiAuthorizations toEqual([bearer])` becomes `meAuthorizations toEqual([bearer])` plus `apiAuthorizations toEqual([bearer, bearer])`. The drafts list is a second API call; both calls must carry the token.
- `RGWWEB02 a reload ends the session`:
  - The heading becomes `'Drafts'`.
  - The URL pattern `/\/sign-in\?returnUrl=%2F$/` becomes `/\/sign-in\?returnUrl=%2Fdrafts$/`. This is just as strict: the operator was on `/drafts`.
- `RGWWEB02 a 401 refreshes the token once and retries`:
  - The heading becomes `'Drafts'`.
  - The `toHaveLength(2)` check and the "first differs from second" check move from `apiAuthorizations` to `meAuthorizations`. The retry under test is the `/v1/me` call; `apiAuthorizations` now also holds the drafts call.
- `web/e2e/headers.spec.ts` changes no assertion. It adds one test and one entry (`'/chunk-abcdEF_h.js': 'no-store'`) to the 404 table.

- [ ] **Step 6: Write the review journey**

Create `web/e2e/review.spec.ts`:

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
  await page.keyboard.press('j');
  await expect(rows.nth(0)).toBeFocused();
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

  expect(fakes.commands).toEqual([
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
  expect(fakes.commands).toHaveLength(1);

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
  await expect(page.getByRole('button', { name: 'Accept proposal' })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Reject proposal' })).toHaveCount(0);
});
```

- [ ] **Step 7: Run every Playwright test**

Run: `npm --prefix web run e2e:image`, then `npm --prefix web run e2e`.
Expected: 18 passed (headers 7, sign-in 6, review 5).

- [ ] **Step 8: Run the other web checks**

Run: `npm --prefix web run lint`, then `npm --prefix web test`.
Expected: lint is clean; 45 tests pass.

- [ ] **Step 9: Commit**

```bash
git add web/e2e/headers.spec.ts
git add web/nginx/default.conf.template
git add web/e2e/fakes.ts
git add web/e2e/sign-in.spec.ts
git add web/e2e/review.spec.ts
git commit -m "Cache lazy chunks as immutable and walk the review journey in Playwright"
```

---

### Task 8: Evidence and the gate build

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (section A.24, rows RGW-UX-01..03)
- Modify: `platform/README.md` (the Rule Governance Workbench `Planned` row)
- Create: `docs/superpowers/evidence/RGW-3-gate.md`

**Interfaces:**
- Consumes:
  - the commits of Tasks 1–7, plus the final-review fix commit if there is one;
  - the task reports: the lint-rule proof (Task 1), the fixture failure proof (Task 2), the build size table (Task 6), and the RED header results and PROC-04 list (Task 7).
- Produces: the evidence record for PROC-08.

- [ ] **Step 1: Run every web check from a clean install**

Run, in order, from the worktree root (npm and Docker steps with the sandbox off):
1. `npm --prefix web ci`
2. `npm --prefix web run api:check`
3. `npm --prefix web run lint`
4. `npm --prefix web run lint:rules`
5. `npm --prefix web test`
6. `npm --prefix web run build`
7. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
8. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`

Expected: all pass, with 45 unit tests, 18 Playwright tests, and an initial bundle near 600 kB. Record each result line.

- [ ] **Step 2: Mark the RGW-3 rows implemented**

In section A.24, change the status of `RGW-UX-01`, `RGW-UX-02` and `RGW-UX-03` from `PLANNED` to `IMPLEMENTED`. Nothing else changes.

In `platform/README.md`, replace this row:

```markdown
| Rule Governance Workbench: review and publication journey, deployment | Planned | phase:RGW-3, phase:RGW-4, phase:RGW-5 | - |
```

with these two rows:

```markdown
| Rule Governance Workbench review: drafts list, AI proposal queue, workbench with accept and reject | Implemented | phase:RGW-3 | RGW-3-gate.md |
| Rule Governance Workbench: publication journey, accessibility scan, deployment | Planned | phase:RGW-4, phase:RGW-5 | - |
```

- [ ] **Step 3: Security pass**

Spec §8 asks for a security check before each gate. Check each item and record the result (pass, or the finding) in the evidence:

- **Untrusted text.**
  - `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing.
  - `lint:rules` passes.
  - The unit test `RGWUX02 shows source text as text, never as markup` passes. The Playwright journey shows the `<b>` ambiguity as text, and `main b` has a count of 0.
- **No external links.** `grep -rn 'http' web/src/app/features web/src/app/shared` finds no URL in a template. Every link uses `routerLink`. The journey asserts that `main a[href^="http"]` has a count of 0.
- **IDs in URLs.** `ComplyApi` encodes every ID (unit test `RGWUX01 encodes IDs so they cannot add a path segment or a query`). An ID of exactly `.` or `..` (for example from a crafted `/drafts/%2E%2E/...` link) is still a dot segment and removes one path segment; the effect is limited to a GET on the same API origin with the operator's token. Commands use IDs from the server's response, not from the URL. Record this as open.
- **Commands.** Accept sends no body, and reject sends only `{reason}` (unit test `RGWUX03 accepts with no body and rejects with only the reason code`; the journey checks `fakes.commands`). No command is retried by the app itself. The interceptor sends any request, commands included, once more after a 401 and a token refresh; this is safe because the server refuses a 401 before it runs the command.
- **Session.**
  - A failed refresh ends the session.
  - Concurrent 401s sign out once.
  - A failed provider sign-out still opens sign-in.
  - Each has a Task 1 unit test.
- **Token handling.** `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment in `firebase-identity-client.ts`. The sign-in Playwright test that checks storage passes.
- **CSP.** No `'unsafe-inline'` or `'unsafe-eval'` was added (`grep -rn "unsafe-" web/nginx web/src` shows the same two lines as at RGW-2). The journey's CSP watcher saw no violation.
- **Caching.** Every lazy chunk is `immutable` (Playwright `RGWWEB03 lazy-loaded chunks are immutable too`). Every other cache rule is unchanged.
- **Dependencies.** `git diff f48d45b -- web/package.json web/package-lock.json` is empty. Run `npm --prefix web audit` and `npm --prefix web audit --omit=dev` (sandbox off), and record both totals. They should equal the RGW-2 totals (D16); any new finding: stop and report.
- **Secrets.** Scan the committed `web/` tree with gitleaks. A worktree's `.git` is a file, so export the tree first:
  - `mkdir -p /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw3-scan`
  - `git archive --format=tar -o /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw3-scan/web.tar HEAD web .gitleaks.toml`
  - `tar -xf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw3-scan/web.tar -C /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw3-scan`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock docker run --rm -v /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw3-scan:/repo -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 dir . --config /repo/.gitleaks.toml --redact --exit-code 1` (sandbox off)

  Expected: `no leaks found`. If it finds anything, stop and report it by path:line. Never add an allowlist entry.

- [ ] **Step 4: Accessibility pass (manual)**

Check against the code and the running image, as in RGW-2 D18c. Record a table of item and result:
- Every table has a caption (visible or `.visually-hidden`) and `scope="col"` headers.
- The reject reasons are a radio group with a legend, and none is checked at first.
- The source and raw-AST toggles are buttons with `aria-expanded`.
- Errors and the `FEATURE_DISABLED` message use `role="alert"`. The verifier banner uses `role="note"`.
- Focus moves to the result after a command (Playwright checks `.result` is focused).
- `j`/`k` move focus in the queue, and there is no single-key accept.
- No stylesheet sets `outline: none`.
- The `templateAccessibility` lint rules are clean.
- The axe scan is deferred to RGW-4 (D12).

- [ ] **Step 5: Write the evidence**

Write `docs/superpowers/evidence/RGW-3-gate.md` with the sections listed after Step 6, with the gate build section left as "pending". The P rows need an evidence record that cites them before the gate build runs.

- [ ] **Step 6: Run the gate build, then fill in its section**

Check that no other Maven build is running, then run the Java gate command.

Expected: BUILD SUCCESS. Every row due at RGW-3 (P0..P5a, RGW-1, RGW-2 and RGW-3) is IMPLEMENTED and verified, and `ReviewCatalogFixtureTest` passed. P5b, RGW-4 and RGW-5 rows are pending. Record the commit, the finish time, the total time, and the summed test counts (unit and integration, across all modules).

**The evidence sections** (`docs/superpowers/evidence/RGW-3-gate.md`), the same as `docs/superpowers/evidence/RGW-2-gate.md`:

1. **Commits:** a table of task, commit and subject.
2. **What is now verified locally:** a table of requirement, component and proof.
   - RGW-UX-01:
     - the unit tests in `comply-api.spec.ts`, `paged-list.spec.ts` and `queue-filter.spec.ts`, by title;
     - the Playwright tests `RGWUX01 RGWUX02 RGWUX03 an operator reviews a draft from the list to the last proposal` and `RGWUX01 the queue says when AI proposals are off`.
   - RGW-UX-02:
     - the unit tests in `rule-proposal.spec.ts`, `predicate-view.spec.ts`, `workbench-page.spec.ts` and `review-store.spec.ts`, by title;
     - `ReviewCatalogFixtureTest#RGWUX02_theReviewFixtureHoldsValidProposalsAndUnchangedNormalizerUnits`, with the Task 2 failure proof;
     - the journey test.
   - RGW-UX-03:
     - the unit tests in `review-store.spec.ts`, `workbench-page.spec.ts`, `comply-api.spec.ts` and `ui-error.spec.ts`, by title;
     - the Playwright tests `RGWUX03 commands are disabled while in flight and nothing shows as decided before the answer`, `RGWUX03 a conflict names the state the item is in now` and `RGWUX03 an operator without the reviewer role sees no commands`.
   - The RGW-2 carry items: the Task 1 interceptor tests, the lint proof, and the Playwright header tests for lazy chunks.
3. **Bundle:** the Task 6 size table (initial total, and each lazy chunk).
4. **Gaps closed:**
   - operators find drafts and proposals without knowing any ID;
   - the workbench puts the source beside the proposal and blocks accept until the source has been opened;
   - accept and reject go through the existing commands, with no optimistic state;
   - the RGW-2 carry items tagged RGW-3 are closed;
   - lazy chunks are cached as immutable.
5. **Gate B decisions applied:** D1–D12, with the human's approval words.
6. **PROC-04: changed assertions:** the Task 7 list, verbatim. List any other change found in the task reports.
7. **Security pass:** the Step 3 results.
8. **Accessibility pass:** the Step 4 table.
9. **Web checks:** the Step 1 result lines.
10. **Gate build:** the command, commit, result, finish time, total time and test counts.
11. **Still open:**
    - Draft validate, approve, reject and publish, their confirmation dialogs, separation of duties, the real-API Playwright journey on Testcontainers, and the axe scan (RGW-4).
    - `comply-web` Terraform, `COMPLY_WEB_ORIGINS`, image registry and signing, and the dev deploy (RGW-5, each separately approved).
    - The drafts and queue pages have no unit tests; Playwright covers them (D12).
    - Every other RGW-2 "Still open" item not closed here, carried as is.
12. **PROC-08:** left as "Pending human approval."

- [ ] **Step 7: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git add platform/README.md
git add docs/superpowers/evidence/RGW-3-gate.md
git commit -m "Record the RGW-3 review workbench gate evidence"
```

Then stop for PROC-08. Silence is not approval.
