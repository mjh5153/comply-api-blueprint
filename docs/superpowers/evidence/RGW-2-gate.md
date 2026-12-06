# RGW-2 — Rule Governance Workbench web foundation: evidence

- Spec: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` (Gate A, a8218ea)
- Plan: `docs/superpowers/plans/2026-12-05-rgw-2-web-foundation.md` (Gate B, recorded at 27d6766)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| Plan | f17428c | Plan RGW-2: web foundation |
| Plan | 27d6766 | Record Gate B approval of the RGW-2 web foundation plan |
| Plan | 4fa4228 | Correct two grep expectations in the RGW-2 plan |
| Plan | 005b88d | Record decision D16: pin typescript-eslint 8.74.0 and record the remaining audit findings |
| Plan | 63b0980 | Add the RGW-WEB-02 implements marker to the plan's ui-error block |
| Plan (D17) | 13f7249 | Allow TypeScript type annotations and empty form defaults in web/src past the password-literal rule (D17) |
| 1 | acd3be2 | Pin CORS headers on 401 and mark the summary-only proposal parameters |
| 2 | 2dd523c | Scaffold the comply-web Angular workspace with pinned versions and raw-HTML lint rules |
| 2 (fix round 1, D16) | ded0fa1 | Pin typescript-eslint 8.74.0 to clear the linter audit findings |
| 3 | 6a3c900 | Generate the admin API types, check they are current, and map API errors to operator messages |
| 3 (fix round 1) | 5dbedd3 | Mark the error mapping as implementing RGW-WEB-02 |
| 4 | 3484d50 | Sign operators in with in-memory Firebase auth, attach tokens to API calls only, and refresh once on 401 |
| 5 | 777644e | Add the operator shell, guarded routes and runtime-configured bootstrap |
| 6 | 5cf2efb | Serve comply-web from unprivileged nginx with a nonce CSP and prove sign-in and headers in Playwright |
| 7 | 0131560 | Add the CI web job: type check, lint, unit tests, build and Playwright against the image |
| 8 | 5f1c368 | Record the RGW-2 web foundation gate evidence |
| Plan (D18) | dbaed08 | Record decision D18: apply the final-review fix wave before the RGW-2 gate |
| Final-review fixes | cb8ebb3 | Apply the RGW-2 final-review fixes: error-page headers and caching, skip link, stricter tests and lint, evidence corrections |
| Evidence wording | aaadf34 | Reword two evidence lines that quoted a type annotation the password-literal rule matches |
| History-scan ignore (D19) | (this commit) | Ignore two historical evidence lines in the full-history secret scan (D19) and settle the gate evidence |

The whole-branch review found no critical issues; the fix wave (D18) is cb8ebb3. A scoped re-review (opus) of dbaed08..aaadf34 found F1 to F9 fixed, no new Critical or Important issues and no PROC-04 violation.

## 2. What is now verified locally

| Requirement | Component | Proof |
|---|---|---|
| RGW-WEB-01 | CI `web` job (`ci.yml`, appended) | `CiWorkflowTest#RGWWEB01_webJobChecksTypesLintsTestsBuildsAndRunsTheImageTests` |
| RGW-WEB-01 | Raw-HTML lint rules | `npm --prefix web run lint:rules`: "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." (D18: 6 became 9). Removal proof (Task 2): with the `insertAdjacentHTML` selector removed the check failed with "Lint rules did not match the fixtures. Missing: lint-fixtures/unsafe.ts:8. Unexpected: none."; restored, it passed again. Before the config existed it listed all 6 lines missing. D18 proof: with the new `Literal[value=...]` and `writeln` selectors removed, the check failed with "Missing: lint-fixtures/unsafe.ts:10, lint-fixtures/unsafe.ts:11, lint-fixtures/unsafe.ts:12"; restored, it passed |
| RGW-WEB-01 | Generated API types are current | `npm --prefix web run api:check`: "Generated API types match admin-catalog.yaml." Drift proof (Task 3): with `// drift` appended it failed with "out of date: types.gen.ts"; after regenerating it matched. Before generation: "out of date: index.ts, types.gen.ts" |
| RGW-WEB-03 | `core/config/app-config.spec.ts` (3) | `RGWWEB03 accepts https origins and localhost only`, `RGWWEB03 rejects malformed identifiers and non-objects`, `RGWWEB03 loads /config.json without the HTTP cache` |
| RGW-WEB-02 | `core/auth/auth.interceptor.spec.ts` (5) | `RGWWEB02 sends the token to the API origin only`, `RGWWEB02 sends no token to origins that only look like the API origin`, `RGWWEB02 refreshes once on 401 and retries with the fresh token`, `RGWWEB02 signs out and opens sign-in after a second 401`, `RGWWEB02 passes other errors through without a retry` |
| RGW-WEB-02 | `core/auth/signed-in.guard.spec.ts` (1) | `RGWWEB02 keeps same-app paths and sends everything else home` |
| RGW-WEB-02 | `core/auth/sign-in-page.spec.ts` (1) | `RGWWEB02 never says which part of the sign-in was wrong` |
| RGW-WEB-02 | `core/errors/ui-error.spec.ts` (4) | `RGWWEB02 maps each conflict code to the changed message`, `RGWWEB02 ignores codes that are object prototype keys`, `RGWWEB02 maps separation of duties and feature disabled to the spec messages`, `RGWWEB02 falls back to the status for unknown codes and never shows server text` |
| RGW-WEB-02 | Playwright `e2e/sign-in.spec.ts` (6) | `RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored`, `RGWWEB02 the skip link moves focus to main without leaving the page`, `RGWWEB02 a reload ends the session`, `RGWWEB02 a 401 refreshes the token once and retries`, `RGWWEB02 a second 401 keeps the operator on sign-in`, `RGWWEB02 a non-operator account is refused` |
| RGW-WEB-03 | Playwright `e2e/headers.spec.ts` (6) | `RGWWEB03 the app shell and app routes are no-cache with security headers`, `RGWWEB03 hashed build output is immutable and index.html has no inline script`, `RGWWEB03 config.json comes from the environment and is never cached`, `RGWWEB03 missing files are 404, not the app shell`, `RGWWEB03 nginx error pages carry the security headers`, `RGWWEB03 each app shell response carries a fresh style nonce that matches its CSP` |
| RGW-WEB-03 | Start-up refusal (Task 6 Step 5) | With `COMPLY_API_ORIGIN` set to an http non-localhost origin the container printed `comply-web: COMPLY_API_ORIGIN is missing or malformed` and exited 1 (the value is not printed). `docker run ... id` printed `uid=101(nginx) gid=101(nginx)` |
| RGW-API-08 | 401 to an allowed origin keeps `Access-Control-Allow-Origin` | `WebOriginsApiIT#RGWAPI08_anAllowedOriginsUnauthorizedResponseKeepsTheAllowOriginHeader` |
| RGW-API-03 | OpenAPI says the summary-only parameters apply only with `view=summary` | `AdminCatalogContractIT#RGWAPI03_summaryOnlyParametersSayTheyApplyOnlyWithViewSummary` |

Unit: 14 tests in 5 files. Playwright: 12 tests. No test contacts any host other than `localhost`; Playwright fakes every
external call with `page.route`, fake origins use `.example.test`, and the fake API origin is `http://localhost:9`.

## 3. Versions

Pinned exactly (no `^` or `~`) in `web/package.json`; Node 26.14.0 in `web/.nvmrc`.

- Runtime: `@angular/{cdk,common,compiler,core,forms,material,platform-browser,router}` 22.3.2, `firebase` 13.4.0, `rxjs` 7.8.2, `tslib` 2.9.1.
- Dev: `@angular/build` 22.3.0, `@angular/cli` 22.3.0, `@angular/compiler-cli` 22.3.2, `@eslint/js` 10.0.1, `@hey-api/openapi-ts` 0.99.0, `@playwright/test` 1.65.2, `angular-eslint` 22.8.0, `eslint` 10.16.0, `jsdom` 31.0.1, `prettier` 3.10.2, `typescript` 6.0.3, `typescript-eslint` 8.74.0 (D16), `vitest` 5.1.2.
- Images: `node:26.14.0-alpine@sha256:454d0b04...` and `nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4...` (full digests in `web/Dockerfile`).

Release-page note (Task 2, read 2026-12-05):

| Page | Finding | Status |
|---|---|---|
| https://angular.dev/reference/releases | Angular 22 Active: released 2026-06-03, active ends 2027-06, LTS ends 2028-06 | Supported |
| https://nodejs.org/en/about/previous-releases | v26 "Lithium" shown as LTS, latest v26.14.0 ("Latest LTS"); the summary did not use the words Active or Maintenance | Treated as supported LTS; `.nvmrc` matches the latest |
| https://firebase.google.com/support/release-notes/js | 13.4.0 released 2026-11-16, latest on the page, no deprecation note. `npm view firebase@13.4.0` and `npm view @angular/core@22.3.2` show no `deprecated` | Supported |

## 4. Gaps closed

- Operators can sign in to a hardened shell (in-memory Firebase session, nonce CSP, unprivileged nginx).
- The API types cannot silently drift from the contract: `api:check` runs in CI before lint.
- Both RGW-1 carry items are closed (the 401 CORS test, and the summary-only parameter descriptions).

## 5. Gate B decisions applied

Approved by the human on 2026-12-05 with the word "Approve", on f17428c; recorded in the plan Status line at 27d6766. D1–D15 as written.

- **D1:** exact pins; Node 26.14.0; both base images pinned by digest.
- **D2:** generated types only behind a hand-written `ComplyApi`; `api:check` guards drift.
- **D3:** runtime `/config.json` from three `COMPLY_*` variables; start-up refuses a malformed value without printing it.
- **D4:** per-response style nonce instead of `'unsafe-inline'`; CSP adds `base-uri`, `form-action`, `object-src`.
- **D5:** in-memory persistence; a reload signs the operator out.
- **D6:** token only to `apiOrigin + '/'`; one refresh and retry on 401; `safeReturnUrl`.
- **D7:** `/v1/me` is hand-typed and decides who may enter.
- **D8:** fixed operator messages; server text never shown.
- **D9:** Vitest through `ng test`; Playwright against the real image with faked network.
- **D10:** the two RGW-1 carry items (tests and descriptions only).
- **D11:** lint bans raw-HTML sinks and `console`; `lint:rules` proves it with fixtures.
- **D12:** no web fonts. **D13:** no empty feature folders. **D14:** initial budget warns at 700 kB.
- **D15:** the `web` CI job runs on pushes and pull requests to main/master (it inherits the workflow-level branch filters; `ci.yml` is append-only).

Added during execution, each a human decision on 2026-12-05:

- **D16** ("Bump ts-eslint, record"): typescript-eslint 8.72.2 to 8.74.0 (ded0fa1) cleared the 7 moderate findings. The remaining audit findings are recorded in section 7.
- **D17** ("Narrow allowlist (Recommended)"): the gitleaks scan of `web/` flagged 4 lines under `property-password-literal`: three parameters named `password` with type `string` (`web/src/app/core/auth/auth.service.ts:19`, `identity-client.ts:6`, `firebase-identity-client.ts:21`) and one empty form default (`sign-in-page.ts:27`). None holds a credential. 13f7249 added one `[[rules.allowlists]]` entry in `.gitleaks.toml`, scoped to `^web/src/.*\.ts$`, that skips only a matched value of exactly `string` (with trailing `)`, `,`, `;` or `:`) or `['',`.
- **D18** ("All, incl. (a)(b)(c) (Recommended)", 2026-12-05, recorded at dbaed08): apply the final-review fix wave before the gate: (a) hashed-asset errors are not cached for a year, (b) the skip link no longer navigates, (c) a manual accessibility pass. Items F1 to F9 are in cb8ebb3.
- **D19** ("Add 2 fingerprints (Recommended)", 2026-12-05): CI's full-history secret scan would flag 2 lines of evidence prose at 5f1c368 (`RGW-2-gate.md:95` and `:120`), each quoting a type annotation, no value; aaadf34 reworded them in the current tree, and history is not rewritten. `.gitleaksignore` gains exactly those two fingerprints under a dated comment. Nothing else is skipped.

## 6. PROC-04: changed assertions

None changed for Tasks 1 to 8. The D18 fix wave (cb8ebb3) added or tightened the assertions below; added only, none removed or loosened.

D18 additions:

- `headers.spec.ts` `RGWWEB03 missing files are 404, not the app shell`: tightened, three added assertions on `Cache-Control` (`no-store` for `/missing-ABCDEFGH.js`, `no-cache` for `/missing.png` and `/.env`).
- `headers.spec.ts` `RGWWEB03 nginx error pages carry the security headers`: new (400 for a 16 KiB header, plus `expectSecurityHeaders`).
- `sign-in.spec.ts` `RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored`: tightened, added: every IndexedDB name is in the allowlist (`firebase-heartbeat-database`), no cookies, the fake token's `eyJ` header is in no console message and not in `page.url()`. Existing localStorage, sessionStorage and `firebaseLocalStorageDb` assertions kept.
- `sign-in.spec.ts` `RGWWEB02 the skip link moves focus to main without leaving the page`: new.
- `ui-error.spec.ts` `RGWWEB02 ignores codes that are object prototype keys`: new (four codes).
- `auth.interceptor.spec.ts` `RGWWEB02 sends no token to origins that only look like the API origin`: new (suffix lookalike and http downgrade).
- `lint-fixtures/unsafe.ts` and `scripts/check-lint-rules.mjs`: three more `unsafe:` lines; expected count raised from 6 to 9 (tightened).

Earlier tasks. Checked in the task reports:

- Task 1: "No existing assertion changed" (the diff's 5 deletions are 4 YAML lines and the old `@Implements` line, which gained `RGW-API-03`).
- Task 7: one new test in `CiWorkflowTest`, no existing assertion changed; `.github/workflows/ci.yml` is +55 lines, 0 removed.
- Tasks 2 to 6: all new files under `web/` (and one generated-scaffold edit: `web/src/main.ts` `console.error` replaced by a rethrow so that `no-console` passes; not a test).

## 7. Security pass

Spec §8 check, first against HEAD 13f7249, re-run for the D18 fix wave. Every item passes or is recorded.

| Check | Result | Where |
|---|---|---|
| Token handling | Pass: no token or session stored | `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment at `web/src/app/core/auth/firebase-identity-client.ts:9`. `inMemoryPersistence` is used at `firebase-identity-client.ts:3,17`. Playwright `RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored` passes and (D18) asserts: localStorage and sessionStorage empty; IndexedDB holds only `firebase-heartbeat-database` (the name actually seen; it holds no token); `context.cookies()` is empty; the fake token's `eyJ` header is in no console message and not in the URL |
| Token scope | Pass | unit tests `RGWWEB02 sends the token to the API origin only` and (D18) `RGWWEB02 sends no token to origins that only look like the API origin` pass |
| Raw HTML | Pass | `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing; `lint:rules` passes and fails when a rule is removed (section 2) |
| CSP | Pass | `grep -rn "unsafe-" web/nginx web/src` prints only `web/nginx/default.conf.template:26` (a comment saying there is none) and `web/src/app/core/config/app-config.spec.ts:13` (the input that proves such a value is refused). The Playwright CSP-violation watcher saw none, and `RGWWEB03 each app shell response carries a fresh style nonce that matches its CSP` passes |
| Configuration injection | Pass | the start-up script refuses a malformed value (section 2, Task 6 Step 5 output) |
| Open redirect | Pass | unit test `RGWWEB02 keeps same-app paths and sends everything else home` (`safeReturnUrl` refuses `//host`, `/\host` and absolute URLs) |
| Messages | Pass | unit test `RGWWEB02 falls back to the status for unknown codes and never shows server text`; `RGWWEB02 never says which part of the sign-in was wrong` |
| Dependencies (D16) | Accepted, recorded (D16): only the expected families | `npm --prefix web audit`: 9 vulnerabilities (6 high, 3 critical). `npm --prefix web audit --omit=dev`: 4 high. The affected packages are `firebase`, `@firebase/firestore`, `@firebase/firestore-compat` and `@grpc/grpc-js` (Firestore and Node-only gRPC; the app imports only `firebase/app` and `firebase/auth`), and `@hey-api/openapi-ts`, `@hey-api/shared`, `@hey-api/json-schema-ref-parser`, `cross-spawn` and `js-yaml` (dev-only generator reading the committed YAML). Audit's suggested fixes are downgrades |
| Image | Pass | `web/nginx/default.conf.template:11` `listen 8080;` and `:13` `server_tokens off;`. `docker run ... id` gave uid 101 (Task 6). Both `FROM` lines in `web/Dockerfile` carry `@sha256:` digests. `ENV NGINX_ENVSUBST_FILTER=^COMPLY_` |
| Secrets | Pass | The committed `web/` tree and `.gitleaks.toml` were exported with `git archive HEAD` (13f7249) and scanned with gitleaks v8.28.0 (`dir .` from `-w /repo`, `--config /repo/.gitleaks.toml --redact --exit-code 1`): `no leaks found`, with the D17 allowlist entry in place. Before D17 the same scan reported the 4 lines in section 5. The controller's probe (a scratch `web/src/probe.ts` with a `password` parameter of type `string` on line 1 and a fake literal on line 2) reported `leaks found: 1`, on line 2 only, so real literals in `web/src` stay flagged |

### Accessibility pass (manual, D18c)

Checked against the code; the axe scan stays deferred (D9, RGW-4).

| Item | Result |
|---|---|
| Every form control has a visible label | Pass. `sign-in-page.html`: Email and Password are `mat-form-field` with `mat-label`; Playwright finds both with `getByLabel` |
| Errors use `role="alert"` | Pass. `sign-in-page.html` `<p class="error" role="alert">`; Playwright asserts `getByRole('alert')` text |
| Skip link works | Pass after F4. `href="#main"` resolved to `/#main` and reloaded the page, which signs the operator out. It now calls `skipToMain` (preventDefault, focus `#main`, which has `tabindex="-1"`). Test `RGWWEB02 the skip link moves focus to main without leaving the page` (RED: navigated to `/#main`, main not focused; GREEN after the fix) |
| Visible focus and focus order | Pass by inspection. No stylesheet sets `outline: none`; Material form fields and buttons keep their focus indicators; `.skip-link:focus` shows the link. Order on sign-in: skip link, email, password, button. In the shell: skip link, sign-out button, then the page content (`main` has `tabindex="-1"`, so it takes focus only from the skip link). Not measured with a screen reader or axe |
| `templateAccessibility` lint rules enabled | Pass. `eslint.config.js` extends `angular.configs.templateAccessibility` for `**/*.html`; `npm --prefix web run lint` is clean |
| axe scan | Deferred (D9, RGW-4) |

## 8. Web checks

From a clean `npm --prefix web ci`, from the worktree root, on 2026-12-05 (after the D18 fixes):

| Command | Result |
|---|---|
| `npm --prefix web ci` | installed; audit notice and the allow-scripts warning only (no install script approved) |
| `npm --prefix web run api:check` | "Generated API types match admin-catalog.yaml." |
| `npm --prefix web run lint` | "All files pass linting." |
| `npm --prefix web run lint:rules` | "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." |
| `npm --prefix web test` | Test Files 5 passed (5); Tests 14 passed (14) |
| `npm --prefix web run build` | initial total 548.63 kB raw (main 540.16 kB, styles 8.46 kB), 127.85 kB transfer; no budget warning |
| `npm --prefix web run e2e:image` | image `comply-web:e2e` built |
| `npm --prefix web run e2e` | 12 passed (18.0s), on a freshly built image. RED before the fixes on the old image: 3 failed, 9 passed (missing-files `Cache-Control`, error-page headers, skip link) |

Leak scan with gitleaks v8.28.0 over a copy of the `web/` working tree plus `.gitleaks.toml` (the tree cb8ebb3 holds): `no leaks found`. Controller re-scan at aaadf34 of the committed `web/`, `docs/superpowers/evidence/`, `docs/superpowers/plans/` and `.gitleaks.toml` (`dir .`): `no leaks found`. History scan as CI runs it (`git` mode over 1510baf..HEAD, with `.gitleaksignore`): before D19 it flagged 2 lines of evidence prose at 5f1c368 (`RGW-2-gate.md:95` and `:120`, each quoting a type annotation, no value); with the D19 fingerprints in place, 19 commits (1510baf..aaadf34) scanned: `no leaks found`; this commit's own changes (evidence, plan, `.gitleaksignore`) scanned in `dir` mode with no ignore file: no new findings (the only hits are the two pre-existing `.gitleaksignore` lines 26 and 28, already fingerprinted at 49a79e6).

## 9. Gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-2 -Dcomply.gate=true`
- Commit: dbaed08 plus the D18 fix wave (the working tree that cb8ebb3 records). Later commits aaadf34 and the D19 commit change only this evidence file and `.gitleaksignore`; neither can affect a test (checked against the `RepositoryHygieneTest` ASSIGNMENT pattern, and the hygiene test re-run after D19), so the full build was not re-run.
- Result: BUILD SUCCESS (all 8 modules; the traceability check ran with `-Dcomply.gate=true`, so every row due at RGW-2 is verified; P5b and RGW-3..RGW-5 rows are pending). A first run at 19:31 failed in `RepositoryHygieneTest` (`SEC18_...noPlaintextPasswordLiteralsInTrackedConfigOrDocs`) on this evidence file, because a line of this record began with the word "Secrets:" followed by text; the line was reworded (no test or allowlist changed) and the full build re-run.
- Finish time: 2026-12-05T19:54:59-05:00 (started 19:43:48).
- Total time: 11:07 min.
- Tests: 865 run, 0 failures, 0 errors, 0 skipped. Counted by summing the `tests`, `failures`, `errors` and `skipped`
  attributes of the `<testsuite>` element in all 224 `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files.
  Unit (surefire) 537, integration (failsafe) 328, unchanged from the Task 8 gate build (this wave changes no Java).

  | Module | Unit | Integration |
  |---|---|---|
  | comply-core | 253 | - |
  | comply-adapters | 143 | 153 |
  | comply-observability | 10 | - |
  | comply-api | 28 | 129 |
  | comply-ingestion | 5 | 25 |
  | comply-scan-worker | 10 | 20 |
  | comply-traceability-check | 88 | 1 |

## 10. Still open

- The drafts, proposal queue and workbench (RGW-3), and the publication journey, conflicts, the real-API Playwright journey and the accessibility pass (RGW-4).
- `comply-web` Terraform, `COMPLY_WEB_ORIGINS`, the image registry and signing for `comply-web`, and the dev deploy (RGW-5, each separately approved).
- The real Firebase API key and operator tenant ID are set only in RGW-5.
- `/v1/me` is not in an OpenAPI document; `Me` is hand-typed (D7).
- A reload signs the operator out (D5).
- No OnPush lint rule (all components use OnPush); add `@angular-eslint/prefer-on-push-component-change-detection` in RGW-3.
- `ui-error.spec` does not cover the 403/404 fallbacks or malformed JSON. The behaviour is correct by inspection. F3 adds a 409 fallback case.
- `ORIGIN_PATTERN` is loose but blocks every injection character; RGW-5 sets the value via Terraform.
- No unit tests for AuthService's `/me` refusal or the guard's UrlTree. Playwright covers both.
- A `getIdToken(true)` error does not sign out, and concurrent 401s each call sign-out, which is idempotent. Handle this in the interceptor in RGW-3.
- A `signOut()` rejection is unhandled. Fix in RGW-3.
- `watchCspViolations` runs in only the first sign-in test.
- Playwright has no catch-all route for unknown hosts; the CSP already confines the page.
- `05-comply-config.sh` has no automated test (manual refusal proof only). It relies on BuildKit `--chmod`. The production pattern accepts `http://localhost`.
- The RGWWEB01 CI test uses substring checks over the job text. The ordered `run:` check carries the weight.
- The `web` CI job runs on pushes and pull requests to main/master only (D15 wording corrected). It has been proven locally only; its first real run is after a push.
- RGW-5: if Identity Platform enforces reCAPTCHA Enterprise for email and password, the CSP must allow its hosts.
- RGW-5: the base image's `/usr/share/nginx/html/50x.html` is still served. This is trivial.
- The accessibility pass above is by inspection; the axe scan is deferred (D9, RGW-4).

## 11. PROC-08

Approved by the human on 2026-12-05 ("Approve"), on e415ace.
