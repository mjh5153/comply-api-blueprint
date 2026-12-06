# RGW-3 — Rule Governance Workbench review: drafts, AI proposal queue and workbench: evidence

- Spec: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` (Gate A, a8218ea)
- Plan: `docs/superpowers/plans/2026-12-06-rgw-3-review-workbench.md` (Gate B, recorded at 086946b)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| Gate B record | 086946b | Record Gate B approval of the RGW-3 review workbench plan |
| 1 | 4c395af | End the session once when token refresh or sign-out fails, and lint for OnPush |
| 1 (plan correction) | 80435c9 | Correct the OnPush lint proof in the RGW-3 plan: OnPush is the Angular 22 default, so opt out with Eager |
| 2 | ac52948 | Add the review fixture of real normalizer units and check it against rule-proposal/1 |
| 3 | fd53b55 | Add the draft and proposal reads, the accept and reject commands, and the conflict message |
| 4 | 8d8bfbc | Add labels, decision history, paged lists and the proposal view helpers |
| 4 (plan correction) | ea00eec | Correct the Page interface in the RGW-3 plan's Task 4 Interfaces to match the verified code: nextCursor is required |
| 5 | fc9703b | Add the review workbench: source beside the proposal, accept and reject through the server |
| 6 | ee2e817 | Add the drafts list, draft detail and proposal queue behind lazy routes |
| 7 | 1e48f13 | Cache lazy chunks as immutable and walk the review journey in Playwright |
| Final-review fix | 0f9173c | Stop the review store and the result focus when the workbench is left during a command |
| Final-review plan corrections | 5732bd7 | Correct three RGW-3 plan statements the final review found inaccurate: the 401 retry of commands, dot-segment IDs, and the CSP as the network control in tests |
| 8 | (this commit) | Record the RGW-3 review workbench gate evidence |

The whole-branch review (opus, 086946b..1e48f13) found no Critical issue and three Important ones: (1) leaving the workbench during a command threw NG0911 and the destroyed store kept sending reads, fixed in 0f9173c (a scoped re-review found it resolved, with two Minor residuals listed in section 11); (2) no test that the Accept guard and the reject reason reset on moving to the next proposal (D5), not fixed (section 11); (3) three inaccurate plan statements, corrected in 5732bd7.

## 2. What is now verified locally

Requirement IDs RGW-UX-01, RGW-UX-02 and RGW-UX-03 are `P` rows (section A.24), now marked IMPLEMENTED. Unit test titles below are exact.

| Requirement | Component | Proof |
|---|---|---|
| RGW-UX-01 | `core/api/comply-api.spec.ts` | `RGWUX01 reads one draft by its ID`, `RGWUX01 always asks for the summary view and passes only the filters given`, `RGWUX01 encodes IDs so they cannot add a path segment or a query` |
| RGW-UX-01 | `shared/data/paged-list.spec.ts` | `RGWUX01 appends the next page and stops when there is no cursor`, `RGWUX01 drops a page still loading when the list starts again`, `RGWUX01 shows a mapped error and keeps what was loaded` |
| RGW-UX-01 | `features/proposals/queue-filter.spec.ts` | `RGWUX01 opens on undecided proposals unless a known status is asked for`, `RGWUX01 moves with j and k only, never with modifiers or while typing` |
| RGW-UX-01 | Playwright `e2e/review.spec.ts` | `RGWUX01 RGWUX02 RGWUX03 an operator reviews a draft from the list to the last proposal`, `RGWUX01 the queue says when AI proposals are off` |
| RGW-UX-02 | `features/proposals/rule-proposal.spec.ts` | `RGWUX02 reads the facts, ambiguities and both confidences`, `RGWUX02 tolerates missing or malformed parts`, `RGWUX02 reads eCFR sections, paragraphs and definitions as the normalizer stores them`, `RGWUX02 reads NIST controls, parts and parameters, and marks withdrawn controls`, `RGWUX02 returns nothing for a unit whose body is not stored` |
| RGW-UX-02 | `features/proposals/predicate-view.spec.ts` | `RGWUX02 reads every predicate/1 operation`, `RGWUX02 marks fact names, values and locators as code`, `RGWUX02 points to the raw AST for anything it does not recognise, and never throws`, `RGWUX02 stops at the depth cap instead of recursing without end` |
| RGW-UX-02 | `features/proposals/workbench-page.spec.ts` | `RGWUX02 keeps accept disabled until the source text is opened`, `RGWUX02 shows source text as text, never as markup` |
| RGW-UX-02 | `features/proposals/review-store.spec.ts` | `RGWUX02 drops a late answer for a proposal that is no longer open` |
| RGW-UX-02 | Java fixture check | `ReviewCatalogFixtureTest#RGWUX02_theReviewFixtureHoldsValidProposalsAndUnchangedNormalizerUnits` (comply-adapters). Task 2 RED: before the fixture existed, `FileNotFoundException: ../../web/e2e/fixtures/review-catalog.json`. Failure proof: with the heading of the first unit cited by p-0001 changed from "Security" to "Securty" the test failed with `[ecfr:45/164/C/164.308(a)(1)(i) body]`; restored (`cmp` against the spike file silent), it passed |
| RGW-UX-02 | Playwright journey | the same journey test as RGW-UX-01. It shows the `<b>` ambiguity as text and asserts `main b` has a count of 0 |
| RGW-UX-03 | `features/proposals/review-store.spec.ts` | `RGWUX03 shows nothing as decided until the server answers, then reads the item again`, `RGWUX03 names the state the server holds after a conflict`, `RGWUX03 falls back to verifier failures, then says when every proposal is decided` |
| RGW-UX-03 | `features/proposals/workbench-page.spec.ts` | `RGWUX03 offers reject without a preselected reason and enables it once one is chosen`, `RGWUX03 offers only reject when the verifier failed, under a banner`, `RGWUX03 offers no command once decided, after the draft moved on, or without the reviewer role`, `RGWUX03 leaving the page during a command sends nothing more and throws nothing` (added by the final-review fix) |
| RGW-UX-03 | `core/api/comply-api.spec.ts` | `RGWUX03 accepts with no body and rejects with only the reason code` |
| RGW-UX-03 | `core/errors/ui-error.spec.ts` | `RGWUX03 names the state the item is in now` |
| RGW-UX-03 | Playwright `e2e/review.spec.ts` | `RGWUX03 commands are disabled while in flight and nothing shows as decided before the answer`, `RGWUX03 a conflict names the state the item is in now`, `RGWUX03 an operator without the reviewer role sees no commands` |
| RGW-WEB-02 (RGW-2 carry) | `core/auth/auth.interceptor.spec.ts` (Task 1) | `RGWWEB02 ends the session when the token refresh itself fails`, `RGWWEB02 calls that fail together sign out and navigate once`, `RGWWEB02 still opens sign-in when the provider sign-out fails`. RED: 3 failed, 14 passed (`expected Error: auth/user-token-expired to match object { status: 401 }`; `expected 2 to be 1`; `Number of calls: 0`); GREEN: 17 passed |
| RGW-WEB-01 (RGW-2 carry) | OnPush lint rule | `@angular-eslint/prefer-on-push-component-change-detection: 'error'`. Lint proof (Task 1, a deviation from the plan, corrected at 80435c9): in Angular 22 OnPush is the default, so deleting the `changeDetection` line is not flagged. With `ChangeDetectionStrategy.Eager` the rule fired: `18:44  error  Components should not opt out of the default ChangeDetectionStrategy.OnPush change detection strategy  @angular-eslint/prefer-on-push-component-change-detection`; restored, `git diff` of the file was empty and lint passed |
| RGW-WEB-03 (RGW-2 carry) | Playwright `e2e/headers.spec.ts` | `RGWWEB03 lazy-loaded chunks are immutable too` (RED on the old nginx config: `chunk-DaLbf1c5.js` expected `public, max-age=31536000, immutable`, received `no-cache`); `RGWWEB03 missing files are 404, not the app shell` (RED: `/chunk-abcdEF_h.js` expected `no-store`, received `no-cache`). Before the template change 2 failed and 5 passed; after it 7 passed |
| RGW-WEB-02 | Playwright `e2e/sign-in.spec.ts` | the six sign-in tests, with the changed assertions in section 6 |

Unit: 46 tests in 12 files. Playwright: 18 tests (headers 7, review 5, sign-in 6). No test contacts any host other than `localhost`; Playwright fakes every external call with `page.route`, and fake origins use `.example.test`.

## 3. Bundle

`npm --prefix web run build` (re-run at Task 8 on 5732bd7; the raw initial total equals Task 6 (599.77 kB); the main and workbench chunks differ by at most 0.12 kB after the final-review fix 0f9173c; no budget warning at the 700 kB limit):

| Chunk | Raw | Transfer |
|---|---|---|
| main-TEJ7HVNK.js (main) | 591.19 kB | 139.11 kB |
| styles-CRJGY4F6.css | 8.58 kB | 1.32 kB |
| **Initial total** | **599.77 kB** | **140.43 kB** |
| workbench-page (lazy) | 41.92 kB | 9.62 kB |
| queue-page (lazy) | 6.66 kB | 2.60 kB |
| draft-page (lazy) | 4.23 kB | 1.64 kB |
| drafts-page (lazy) | 3.09 kB | 1.35 kB |
| four small unnamed lazy chunks | 1.96 kB, 1.22 kB, 715 B, 699 B | 887 B, 510 B, 715 B, 699 B |

RGW-2 initial total was 548.63 kB; the rise is the router, the shared list and label code, and the Material radio and button modules.

## 4. Gaps closed

- Operators find drafts and proposals without knowing any ID: sign-in lands on the drafts list, the draft page links into the queue by status, and the queue opens on proposals awaiting review.
- The workbench puts the source text beside the proposal and keeps Accept disabled until the source panel has been opened for that proposal. Reject needs a reason and none is preselected.
- Accept and reject go through the existing commands, with no optimistic state: nothing shows as decided until the server answers, then the item is read again, and a conflict names the state it is in now (the "now X" part RGW-2 D8 left to RGW-3).
- The RGW-2 carry items tagged RGW-3 are closed: the OnPush lint rule, sign-out when the token refresh fails, one shared sign-out for concurrent 401s, a handled `signOut()` rejection, and `watchCspViolations` in the review journey.
- Lazy chunks are cached as immutable (D10).

## 5. Gate B decisions applied

Approved by the human on 2026-12-06 with the words "Subagent driven", on fa4c480, with D1–D12 as written; recorded in the plan Status line at 086946b.

- **D1:** scope: drafts list, read-only draft detail, proposal queue, workbench with accept and reject. Validate, approve, reject and publish of drafts, confirmation dialogs, the real-API journey and the axe scan are RGW-4. See section 11 for the one deviation (the end-of-queue link).
- **D2:** lazy routes; `/` redirects to `/drafts`; `withComponentInputBinding()`; page titles set.
- **D3:** `PagedList<T>` with "Load more"; drafts 25 and proposals 50 per page, in server order; nothing sorts by confidence; the queue opens on Awaiting review.
- **D4:** `j`/`k` move focus in the queue; no single-key commands; focus moves to the result after each command.
- **D5:** source panel closed at first, Accept disabled until it is opened, no preselected reject reason, verifier-failed banner with Reject only, predicate tree with a raw AST toggle, depth cap 32, unit text by interpolation only.
- **D6:** commands offered only with `CATALOG_REVIEWER`, draft `DRAFT_AI_PROPOSED` and an allowed status; no optimistic update; the item is read again after every command; conflicts name the current state; late answers dropped.
- **D7:** the review fixture is real normalizer output, checked in Java by `ReviewCatalogFixtureTest`.
- **D8:** the Playwright fakes model the server's transitions; three sign-in tests change (section 6).
- **D9:** the four RGW-2 carry items.
- **D10:** the hashed-asset pattern becomes `^/[A-Za-z0-9_-]+-[A-Za-z0-9_-]{8}\.(js|css)$`, amending the RGW-2 fixed value.
- **D11:** no external links.
- **D12:** unit tests for the logic; the drafts and queue pages are covered by Playwright only; manual accessibility pass here; axe in RGW-4.

Final-review fix scope: human chose "Leave-mid-decision fix (Recommended)" only (2026-12-06). Important finding 2 and the other findings listed in section 11 were not chosen for the fix wave.

## 6. PROC-04: changed assertions

No assertion was removed or loosened in Tasks 1 to 8 or in the final-review fix. Changed assertions (Task 7), all in `web/e2e`, and caused by sign-in now landing on the drafts list, which makes a second API call:

- `sign-in.spec.ts` test 1 (`RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored`): heading `Operator workspace` became `Drafts`; `Signed in as operator-1.` became the `mat-toolbar .who` text `operator-1`; added `No drafts yet.`; `apiAuthorizations [bearer]` became `meAuthorizations [bearer]` plus `apiAuthorizations [bearer, bearer]`.
- `sign-in.spec.ts` reload test (`RGWWEB02 a reload ends the session`): heading became `Drafts`; `returnUrl` `%2F` became `%2Fdrafts`.
- `sign-in.spec.ts` 401 refresh test (`RGWWEB02 a 401 refreshes the token once and retries`): heading became `Drafts`; the length-2 and first-differs-from-second checks moved to `meAuthorizations`.

Added only, no existing assertion changed:

- `headers.spec.ts`: new test `RGWWEB03 lazy-loaded chunks are immutable too`, and a `'/chunk-abcdEF_h.js': 'no-store'` entry in the 404 table.
- Task 1: three new tests and extra fields on `FakeIdentity` in `auth.interceptor.spec.ts`; existing assertions unchanged.
- Final-review fix (0f9173c): one new unit test, `RGWUX03 leaving the page during a command sends nothing more and throws nothing`; new assertions only.
- Tasks 2 to 6: new files.

## 7. Security pass

Spec §8 check, run on 2026-12-06 against the tree after 5732bd7.

| Check | Result | Where |
|---|---|---|
| Untrusted text | Pass | `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing. `lint:rules`: "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." Unit test `RGWUX02 shows source text as text, never as markup` passes. The journey shows the `<b>` ambiguity as text and `main b` has a count of 0 |
| No external links | Pass | `grep -rn 'http' web/src/app/features web/src/app/shared` prints only `@angular/common/http` imports and the `https://api.example.test` constants in three spec files (`review-store.spec.ts:8`, `workbench-page.spec.ts:12`, `paged-list.spec.ts:1`); no template holds a URL. Every link uses `routerLink`. The journey asserts `main a[href^="http"]` has a count of 0 |
| IDs in URLs | Pass, one item open | `ComplyApi` encodes every ID (unit test `RGWUX01 encodes IDs so they cannot add a path segment or a query`). Open: an ID of exactly `.` or `..` (for example from a crafted `/drafts/%2E%2E/...` link) is still a dot segment and removes one path segment; the effect is limited to a GET on the same API origin with the operator's token. Commands use IDs from the server's response, not from the URL |
| Commands | Pass | Accept sends no body and reject sends only `{reason}` (unit test `RGWUX03 accepts with no body and rejects with only the reason code`; the journey checks `fakes.commands`). The app does not retry a command itself. The interceptor sends any request, commands included, once more after a 401 and a token refresh; this is safe because the server refuses a 401 before it runs the command |
| Session | Pass | A failed refresh ends the session; concurrent 401s sign out once; a failed provider sign-out still opens sign-in. Task 1 unit tests `RGWWEB02 ends the session when the token refresh itself fails`, `RGWWEB02 calls that fail together sign out and navigate once`, `RGWWEB02 still opens sign-in when the provider sign-out fails` |
| Token handling | Pass | `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment at `web/src/app/core/auth/firebase-identity-client.ts:9`. The sign-in Playwright test that checks storage passes |
| CSP | Pass | `grep -rn "unsafe-" web/nginx web/src` prints the same two lines as at RGW-2: `web/nginx/default.conf.template:26` (a comment saying there is none) and `web/src/app/core/config/app-config.spec.ts:13` (the input that proves such a value is refused). The journey's CSP watcher saw no violation |
| Caching | Pass | `RGWWEB03 lazy-loaded chunks are immutable too` passes. Every other cache rule is unchanged |
| Dependencies | Pass, equal to RGW-2 (D16) | `git diff f48d45b -- web/package.json web/package-lock.json` is empty. `npm --prefix web audit`: 9 vulnerabilities (6 high, 3 critical). `npm --prefix web audit --omit=dev`: 4 high. Both equal the RGW-2 totals; no new finding |
| Secret scan | Pass | The committed `web/` tree and `.gitleaks.toml` were exported with `git archive HEAD` and scanned with gitleaks v8.28.0 (`dir .` from `-w /repo`, `--config /repo/.gitleaks.toml --redact --exit-code 1`, the RGW-2 method): `no leaks found`, with the D17 allowlist entry unchanged. Note: with `dir /repo` (absolute paths) the path-scoped D17 entry does not match and the scan reports the same four D17 lines (`auth.service.ts:22`, `firebase-identity-client.ts:21`, `identity-client.ts:6`, `sign-in-page.ts:27`; each a parameter named for the credential with the type `string`, or an empty form default; none holds a value); no allowlist or ignore entry was added |

## 8. Accessibility pass

Manual, against the code and the running image (D12). The axe scan stays in RGW-4.

| Item | Result |
|---|---|
| Every table has a caption and `scope="col"` headers | Pass. `drafts-page.html` (caption "Drafts"), `queue-page.html` (caption "Proposals") and `decision-history.ts` (caption from the page) each have a `visually-hidden` `<caption>`, `scope="col"` headers and a `scope="row"` first cell |
| Reject reasons are a radio group with a legend, none checked at first | Pass. `workbench-page.html:157` `<legend id="reject-legend">Reason for rejecting</legend>`, `mat-radio-group` labelled by it; unit test `RGWUX03 offers reject without a preselected reason and enables it once one is chosen` |
| Source and raw-AST toggles are buttons with `aria-expanded` | Pass. `workbench-page.html:38` and `:76` |
| Errors and `FEATURE_DISABLED` use `role="alert"`; the verifier banner uses `role="note"` | Pass. `role="alert"` in the drafts, draft, queue, workbench and sign-in pages; `role="note"` at `workbench-page.html:18` |
| Focus moves to the result after a command | Pass. `workbench-page.ts:114` focuses the result region after render; the journey asserts `.result` is focused |
| `j`/`k` move focus in the queue; no single-key accept | Pass. `queue-filter.ts:34` maps only `j` and `k`, ignoring modifiers and typing; the workbench has no key handler (unit test `RGWUX01 moves with j and k only, never with modifiers or while typing`) |
| No stylesheet sets `outline: none` | Pass. `grep -rn 'outline' web/src` finds only `appearance="outline"` on the two sign-in form fields |
| `templateAccessibility` lint rules clean | Pass. `eslint.config.js:42` extends `angular.configs.templateAccessibility`; `npm --prefix web run lint` is clean |
| Single-key shortcut can be turned off (WCAG 2.1.4) | Gap, RGW-4 (RGW-UX-05). The page-wide `j`/`k` handler cannot be turned off or remapped |
| Focus after "Next proposal" | Gap, RGW-4. Focus falls to `<body>` |
| Disabled Accept and its hint | Gap, RGW-4. A disabled Accept leaves the tab order, so its `aria-describedby` hint is rarely announced; the hint text is visible |
| axe scan | Deferred (D12, RGW-4) |

## 9. Web checks

From a clean `npm --prefix web ci`, from the worktree root, on 2026-12-06 after 5732bd7:

| Command | Result |
|---|---|
| `npm --prefix web ci` | installed; audit notice and the allow-scripts warning only |
| `npm --prefix web run api:check` | "Generated API types match admin-catalog.yaml." |
| `npm --prefix web run lint` | "All files pass linting." |
| `npm --prefix web run lint:rules` | "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." |
| `npm --prefix web test` | Test Files 12 passed (12); Tests 46 passed (46) |
| `npm --prefix web run build` | initial total 599.77 kB raw (main 591.19 kB, styles 8.58 kB), 140.43 kB transfer; no budget warning |
| `npm --prefix web run e2e:image` | image `comply-web:e2e` built |
| `npm --prefix web run e2e` | 18 passed (27.6s), on the freshly built image |

## 10. Gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-3 -Dcomply.gate=true`
- Commit: 5732bd7, plus this evidence file and the two row edits (A.24 and `platform/README.md`) in the working tree; this commit adds only those three files.
- Result: BUILD SUCCESS (all 8 modules; the traceability check ran with `-Dcomply.gate=true`, so every row due at RGW-3 is verified: P0..P5a, RGW-1, RGW-2 and RGW-3; P5b, RGW-4 and RGW-5 rows are pending). `ReviewCatalogFixtureTest` passed (Tests run: 1, Failures: 0, Errors: 0).
- Finish time: 2026-12-06T12:45:00-05:00 (started 12:33:12).
- Total time: 11:42 min.
- Tests: 866 run, 0 failures, 0 errors, 0 skipped. Counted by summing the `tests`, `failures`, `errors` and `skipped`
  attributes of the `<testsuite>` element in all 225 `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files.
  Unit (surefire) 538, integration (failsafe) 328. Against the RGW-2 gate (865) the only change is the one new test, `ReviewCatalogFixtureTest`.

  | Module | Unit | Integration |
  |---|---|---|
  | comply-core | 253 | - |
  | comply-adapters | 144 | 153 |
  | comply-observability | 10 | - |
  | comply-api | 28 | 129 |
  | comply-ingestion | 5 | 25 |
  | comply-scan-worker | 10 | 20 |
  | comply-traceability-check | 88 | 1 |

## 11. Still open

Carried from RGW-4 and RGW-5 scope:

- Draft validate, approve, reject and publish, their confirmation dialogs, separation of duties, the real-API Playwright journey on Testcontainers, and the axe scan (RGW-4).
- `comply-web` Terraform, `COMPLY_WEB_ORIGINS`, image registry and signing, and the dev deploy (RGW-5, each separately approved).
- RGW-5 hardening: with immutable lazy chunks and `no-cache` on `index.html`, a tab left open across a deploy gets a 404 on old chunk names, and a reload ends the in-memory session.
- RGW-5: if Identity Platform enforces reCAPTCHA Enterprise for email and password, the CSP must allow its hosts. The real Firebase API key and operator tenant ID are set only in RGW-5.

Final review, not chosen for the fix wave (human decision, 2026-12-06):

- Important 2: the D5 reset of the Accept guard and of the reject reason on moving to the next proposal has no test. The behaviour is implemented (the `workbench-page.ts` effect).
- D1 deviation: the plan says the end of the queue offers a link back to the draft; the workbench shows only the text "All proposals in this draft are decided."
- `review.spec.ts` checks the length of `fakes.commands` without retrying after UI-only waits (a small race; `expect.poll` would fix it).
- Final-fix residuals: `nextUndecided` can send one more `listProposals` if the page is destroyed during the first list request; the `destroyed` guard in `run()` is not pinned independently by a test, and the test's error capture relies on the `unhandledrejection` event firing in the test environment (the RED run failed earlier, on the extra requests, so the NG0911 path itself was not seen red).
- IDs of exactly `.` or `..` stay dot segments (section 7).
- Design question for the approver: Accept is allowed once the source panel is open even when the unit's body is not stored ("The source text for this unit is not stored.").
- A signed-in operator without the reviewer role sees "No decision can be made here: ..." naming states, not the missing role; the role explanation is RGW-4.
- The conflict message can show "undefined" for a status or state this release does not know (no raw-code fallback).
- The "This unit" heading is chosen by position in `citedUnits`, relying on the server ordering the proposal's own unit first.
- The nginx hashed-asset pattern would mark any `name-XXXXXXXX.js|css` immutable (no unhashed such file exists today); the lazy-chunk header test finds chunks by scraping `main-*.js`.
- Accessibility gaps from section 8 (RGW-4, RGW-UX-05).

Test coverage and deferred minors:

- The drafts and queue pages have no unit tests; Playwright covers them (D12).
- Deferred minors from the task reviews: Task 1 (the non-`HttpErrorResponse` retry error path is untested; a refresh plus sign-out failure is untested; the OnPush rule cannot catch an omitted `changeDetection`, which is harmless because omitted means OnPush in Angular 22); Task 2 (the fixture path is relative to the module directory; a duplicate-locator map); Task 3 (missing edge tests); Task 4 (malformed predicate rendering; the decision-history "Failed" label; missing component and edge tests); Task 5 (untested 5xx, `FEATURE_DISABLED`, a failed 409 re-read, and the `decide()` refusal paths); Task 6 (filter links replace the query string; a silent `getDraft` failure on the queue).

Carried unchanged from RGW-2 "Still open":

- `/v1/me` is not in an OpenAPI document; `Me` is hand-typed (D7). A reload signs the operator out (D5).
- `ui-error.spec` does not cover the 403/404 fallbacks or malformed JSON.
- `ORIGIN_PATTERN` is loose but blocks every injection character; RGW-5 sets the value via Terraform.
- No unit tests for AuthService's `/me` refusal or the guard's UrlTree; Playwright covers both.
- Playwright has no catch-all route for unknown hosts; the CSP already confines the page.
- `05-comply-config.sh` has no automated test (manual refusal proof only). It relies on BuildKit `--chmod`. The production pattern accepts `http://localhost`.
- The RGWWEB01 CI test uses substring checks over the job text. The ordered `run:` check carries the weight.
- The `web` CI job runs on pushes and pull requests to main/master only; it has been proven locally only, and its first real run is after a push.
- RGW-5: the base image's `/usr/share/nginx/html/50x.html` is still served.
- The `npm audit` findings accepted at D16 remain (section 7).

## 12. PROC-08

Approved by the human on 2026-12-06 ("Approve"), on 394fb85.
