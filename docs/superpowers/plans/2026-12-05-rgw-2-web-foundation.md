# RGW-2 — Rule Governance Workbench web foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- `web/` holds an Angular workspace that builds, lints and unit-tests in CI. Lint rejects raw-HTML sinks, and a fixture check proves that it does (RGW-WEB-01).
- Operators sign in to the operator tenant with the Firebase Auth JS SDK. The ID token stays in memory: it is never logged and never written to web storage. A reload ends the session (RGW-WEB-02).
- `comply-web` is an unprivileged nginx image. It sends the §7 CSP and headers and the §7 cache rules, and it refuses to start on a missing or malformed setting (RGW-WEB-03).
- The API types are generated from the committed `admin-catalog.yaml`. A check fails the build when they are stale (spec §11).
- Two RGW-1 carry items close:
  - an IT proves that a 401 to an allowed origin keeps `Access-Control-Allow-Origin`;
  - the OpenAPI document says which proposal-list parameters apply only with `view=summary`.
- Everything is proven on one machine. Nothing is planned, applied, pushed or deployed.

**Architecture:**
- `web/` sits at the repo root, outside the Maven reactor. It is an Angular 22 standalone, zoneless app with SCSS and no SSR.
- `src/app/core/config`: `AppConfig`, `APP_CONFIG`, `parseAppConfig`, `loadAppConfig`.
  - `main.ts` fetches `/config.json` (no HTTP cache) before bootstrap.
  - nginx renders that file from three `COMPLY_*` environment variables, so one image serves every environment.
- `src/app/core/api`:
  - `generated/` holds the types from `@hey-api/openapi-ts` (types only, no generated HTTP client).
  - `ComplyApi` is a hand-written `HttpClient` wrapper, so the interceptor applies to every call.
  - `Me` is hand-typed: `/v1/me` is not in `admin-catalog.yaml`.
- `src/app/core/auth`:
  - `IdentityClient` is an interface. `FirebaseIdentityClient` implements it with in-memory persistence and the operator tenant.
  - `AuthService` holds `me` as a signal.
  - `authInterceptor` attaches the token to API-origin calls only. On a 401 it refreshes once and retries; after a second 401 it signs out and opens sign-in.
  - `signedInGuard` and `safeReturnUrl` protect routes. `SignInPage` and `signInMessage` handle sign-in.
- `src/app/core/errors`: `toUiError` maps a failure to one of nine kinds with fixed operator messages. Server text is never shown.
- `src/app/features/home`: the placeholder landing page behind the guard. RGW-3 replaces it.
- `nginx/`: the server template, the shared security-header include, and a start-up check script. The `Dockerfile` has two stages (Node build, nginx-unprivileged serve).
- `e2e/`: Playwright runs against the built image. The API and Identity Toolkit are faked with `page.route`, so nothing leaves the machine.
- `comply-api`:
  - `WebOriginsApiIT` gains the 401 test.
  - `admin-catalog.yaml` gains four parameter descriptions.
  - `AdminCatalogContractIT` gains a test for those descriptions.
- `comply-traceability-check`: `CiWorkflowTest` gains a test that pins the new `web` job.
- `.github/workflows/ci.yml`: a `web` job is appended at the end of the file.

**Tech Stack:** Angular 22.3 (standalone, zoneless, `@angular/build`), Angular Material/CDK 22.3.2, Firebase JS SDK 13.4.0 (`firebase/auth` only), RxJS 7.8.2, TypeScript 6.0.3, Vitest 5.1.2 with jsdom 31.0.1 through `ng test`, ESLint 10.16.0 with angular-eslint 22.8.0 and typescript-eslint 8.74.0, Prettier 3.10.2, `@hey-api/openapi-ts` 0.99.0, Playwright 1.65.2 (Chromium), Node 26.14.0, npm 11.17.0, nginx-unprivileged 1.30.6. Java side: unchanged (Spring Boot 3.5.6, JUnit 5, AssertJ, `java.net.http.HttpClient` on localhost).

**Specs:**
- This work: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md`:
  - §3 rows RGW-WEB-01..03;
  - §4 (structure, generated client, pinned versions);
  - §6 (error table);
  - §7 (threat model, CSP, caching, cost);
  - §8 (UI tests);
  - §9 (RGW-2 scope);
  - §11 (generated-client check).
  - Gate A was approved on 2026-12-05 and recorded in a8218ea.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs. Register rows RGW-WEB-01..03 are in section A.24, with verification `P`.
- RGW-1 carry items: `docs/superpowers/evidence/RGW-1-gate.md` §9, "Carried to RGW-2".
- The Gate B decisions below amend the RGW spec once approved.

**Status:** Approved at Gate B (human, 2026-12-05, "Approve", on f17428c), with D1–D15 as written.

## Decisions for Gate B

These came out of a planning spike: a full Angular 22 workspace built in the session scratchpad, then linted, unit-tested, built into the nginx image and run under Playwright. Every code block below comes from that spike, which passes 12 unit tests and 10 Playwright tests. D1, D3, D4, D5 and D14 add detail the approved spec does not have, so they need a human answer.

1. **D1: exact version pins.**
   - `package.json` pins every direct dependency exactly, with no `^` or `~`. The versions are in the Tech Stack line and in Task 2.
   - Node is `26.14.0` in `.nvmrc`, in CI (via `node-version-file`) and in the build image. Node 26 has been Active LTS since 2026-10-28. npm is `11.17.0` (`packageManager`).
   - Both base images are pinned by digest: `node:26.14.0-alpine@sha256:454d0b04…` and `nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4…`. The full digests are in the Dockerfile in Task 6.
   - Spec §4 says versions come "from their official release pages". During planning, the Angular support table could not be read live. So Task 2 Step 1 re-checks the Angular, Node and Firebase JS SDK release pages before anything is installed, and records what it finds in the evidence. If any pinned version is out of support, the task stops and asks.
   - Local runs may use another Node version: the spike also passed on Node 24.19.0. CI and the image use 26.14.0.
2. **D2: generated types only, behind a hand-written `ComplyApi`.**
   - `@hey-api/openapi-ts` runs with only the `@hey-api/typescript` plugin. It writes `src/app/core/api/generated/{index.ts,types.gen.ts}`.
   - `ComplyApi` calls Angular's `HttpClient`, so the auth interceptor and `HttpTestingController` apply to every call. A generated fetch client would bypass both.
   - The generated files are committed and excluded from lint.
   - `npm run api:check` regenerates into a temp folder and compares names and contents. If anything differs it fails with "Generated API types are out of date: X. Run npm run api:generate." CI runs this check before lint (spec §11).
3. **D3: runtime `/config.json`, one image for every environment.**
   - nginx serves `/config.json` from `COMPLY_API_ORIGIN`, `COMPLY_FIREBASE_API_KEY` and `COMPLY_OPERATOR_TENANT_ID`, with `Cache-Control: no-store`.
   - The start-up script `05-comply-config.sh` checks each value against a strict pattern and exits 1 on any miss, naming the variable but never its value. These values go into the CSP header and the JSON, so a quote, space or newline must never reach them.
   - The browser parses the same patterns again (`parseAppConfig`) and fetches the file with `cache: 'no-store'`.
   - The Firebase web API key is a project identifier, not a secret. It is still never committed: RGW-5 sets it through Terraform.
4. **D4: a per-response style nonce instead of `'unsafe-inline'`.**
   - Angular Material and Angular inject `<style>` elements at runtime, and the spec's CSP (`default-src 'self'`, no inline script) blocks them.
   - Fix:
     - `index.html` has `<app-root ngCspNonce="COMPLY_CSP_NONCE">`.
     - nginx replaces that marker with `$request_id` on every `index.html` response (`sub_filter_once off`).
     - The CSP sends `style-src 'self' 'nonce-$request_id'` from the same variable.
   - The production build sets `inlineCritical: false` (critical-CSS inlining would add an inline `onload` handler) and `fonts: false` (no font inlining).
   - The full CSP is `default-src 'self'; style-src 'self' 'nonce-<id>'; connect-src 'self' <api origin> https://identitytoolkit.googleapis.com https://securetoken.googleapis.com; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'`. `base-uri`, `form-action` and `object-src` are additions to spec §7.
   - Script remains `'self'` only.
5. **D5: in-memory Firebase persistence: a reload signs the operator out.**
   - `initializeAuth(app, { persistence: inMemoryPersistence })`, and `auth.tenantId` is the operator tenant. Nothing goes to `localStorage`, `sessionStorage` or IndexedDB.
   - A Playwright test proves that all three stay empty after sign-in.
   - The cost is a fresh sign-in after every reload or new tab. This is the strict reading of RGW-WEB-02.
6. **D6: 401 policy.**
   - The interceptor adds `Authorization: Bearer` only when the request URL starts with `apiOrigin + '/'`.
   - On a 401 it forces one token refresh and retries once. A second 401, or a failed refresh, signs out and navigates to `/sign-in?returnUrl=<current path>`.
   - `safeReturnUrl` accepts only paths that start with a single `/`. Anything else, including `//host` and `/\host`, goes to `/`.
7. **D7: `/v1/me` is hand-typed and decides who may enter.**
   - Sign-in calls `GET /v1/me` after the Firebase sign-in.
   - A 403 from `/v1/me` (a tenant user, not an operator) signs out and shows "This account cannot use the operator workspace."
   - `Me` mirrors `MeResponse.java`. Adding `/v1/me` to the OpenAPI document is not in RGW-2's scope.
8. **D8: fixed operator messages.**
   - `toUiError` maps the spec §6 codes (`ILLEGAL_TRANSITION`, `CONCURRENT_UPDATE` and `PUBLICATION_CONFLICT` to `changed`, plus `SEPARATION_OF_DUTIES` and `FEATURE_DISABLED`) and every other status to one of nine kinds, each with a fixed message.
   - Server `title`/`detail` text, tokens and stack traces are never shown.
   - The "now X" part of the §6 conflict message needs the reloaded item, so RGW-3 adds it. RGW-2 shows "This item changed since you opened it."
   - `signInMessage` never says whether the email or the password was wrong.
9. **D9: test layers.**
   - Unit tests use `ng test` (the `@angular/build:unit-test` builder, which is Vitest with jsdom), the framework default named in spec §8.
   - Playwright runs against the real nginx image (`docker run` on port 8081). It fakes the API at `http://localhost:9` and the Identity Toolkit and Secure Token endpoints with `page.route`, so no request leaves the machine. Only Chromium runs.
   - The real-API journey on Testcontainers is RGW-4 (spec §8), not RGW-2.
   - No accessibility scan yet: RGW-2 has one form. The axe scan arrives with the journey in RGW-4.
10. **D10: the RGW-1 carry items.**
    - New `WebOriginsApiIT` test: a 401 to an allowed origin (no token, or a bad token) still carries `Access-Control-Allow-Origin` and no `Access-Control-Allow-Credentials`. This pins existing behaviour: CORS runs at +15, before authentication at +30.
    - `admin-catalog.yaml`: the `listAiProposals` parameters `view`, `status`, `cursor` and `limit` gain descriptions. `view` says that without it, `status`, `cursor` and `limit` are ignored. The other three start "Only with view=summary." Their `$ref` siblings are valid in OpenAPI 3.1, and the generator copies them into the TypeScript JSDoc; the spike checked this.
    - New `AdminCatalogContractIT` test, tagged `RGW-API-03`.
    - PROC-04 consequence: none. Both carry items only add tests.
11. **D11: lint rules belong to RGW-WEB-01, and a fixture check proves they fire.**
    - `eslint.config.js` bans `bypassSecurityTrust*`, `innerHTML`/`outerHTML`, `insertAdjacentHTML` and `document.write` in TypeScript, and `[innerHTML]`/`[outerHTML]` bindings in templates (any case). It also bans `console` (`no-console: error`), so no token can be logged.
    - `npm run lint:rules` lints `lint-fixtures/` (outside `ng lint`'s patterns) and requires exactly one matching error on each of the six lines marked `unsafe:`, and none elsewhere. The spike confirmed that removing one rule makes the check fail.
12. **D12: no web fonts.** The Material theme uses `system-ui, sans-serif`, so the CSP never needs a font or style host.
13. **D13: no empty feature folders.** RGW-2 creates `core/` and `features/home` only. `features/drafts`, `features/proposals`, `features/publication` and `shared/ui` arrive with their first code in RGW-3/RGW-4.
14. **D14: the initial bundle budget warns at 700 kB.**
    - The initial bundle is 548 kB raw (128 kB transferred), mostly Firebase Auth and Material.
    - The Angular default warning is 500 kB, so the plan raises `maximumWarning` to `700kB` and keeps `maximumError` at `1MB`.
15. **D15: the CI `web` job runs on every push and pull request.**
    - It needs nothing from `platform` and reads no secrets. Permissions are `contents: read`.
    - It builds the image locally for Playwright and never pushes it. Publishing `comply-web` is RGW-5.
    - npm 11 blocks dependency install scripts by default. No script is approved, and the image build uses `npm ci --ignore-scripts`.
16. **D16: npm audit (added during execution, human decision 2026-12-05: "Bump ts-eslint, record").**
    - With the Task 2 pins, `npm audit` reported 16 findings (3 critical, 6 high, 7 moderate). None reaches the browser bundle or the image.
    - typescript-eslint moves from 8.72.2 to 8.74.0, which clears the 7 moderate findings (minimatch, linter only).
    - Kept and recorded in the evidence: firebase 13.4.0 (4 high, in Firestore and Node-only gRPC; the app imports only `firebase/app` and `firebase/auth`), and `@hey-api/openapi-ts` 0.99.0 (3 critical, 2 high: Windows-only cross-spawn and js-yaml slowdowns in a dev-only generator that reads the committed YAML). Audit's suggested fixes for these are downgrades.
    - Task 8 records `npm --prefix web audit` and `npm --prefix web audit --omit=dev` totals in the evidence.
17. **D17: gitleaks allowlist for web/ (added during execution, human decision 2026-12-05: "Narrow allowlist (Recommended)").**
    - The Task 8 gitleaks scan flagged 4 lines under `property-password-literal`. Three are the TypeScript annotation `password: string` and one is the empty form default `password: ['', Validators.required]`. None contains a credential.
    - `.gitleaks.toml` gains one `[[rules.allowlists]]` entry scoped to `^web/src/.*\.ts$` that skips only a matched value of exactly `string` (with trailing `)`, `,`, `;` or `:`) or `['',`. Every other literal stays flagged; a probe file with a fake literal in `web/src` is still reported.
    - Task 8 records the scan result and the probe in the security pass.
18. **D18: final-review fix wave (added during execution, human decision 2026-12-05: "All, incl. (a)(b)(c) (Recommended)").**
    - The final whole-branch review found no critical issues. One fix wave applies every item it ruled fix-before-gate, including three that depart from this plan's text:
      - (a) The hashed-asset location sends `Cache-Control: no-store` on error responses instead of a year-long `immutable` (Task 6 block, hashed-asset `add_header`).
      - (b) The skip link moves focus to `main` without navigating, so it never reloads the app (Task 5 `app.html`).
      - (c) The gate evidence includes a short manual accessibility pass (spec §8), instead of deferring it all to RGW-4. The axe scan stays deferred (D9).
    - Also in the wave:
      - a server-level security-header include for nginx's own error pages
      - `Object.hasOwn` in `toUiError`
      - stronger "nothing stored" and token-scope tests
      - `implements:` markers on the shell files
      - lint selectors for string-literal `innerHTML`/`outerHTML` and `document.write`/`writeln`
      - evidence corrections
    - Tests are only added or tightened (PROC-04). Every other review finding is recorded as a known gap in the evidence.
19. **D19: history-scan fingerprints (added during execution, human decision 2026-12-05: "Add 2 fingerprints (Recommended)").**
    - CI's full-history gitleaks scan flags 2 lines of evidence prose at 5f1c368 (`docs/superpowers/evidence/RGW-2-gate.md:95` and `:120`). Each quotes a type annotation, not a value. aaadf34 reworded them in the current tree; history is not rewritten.
    - `.gitleaksignore` gains exactly those two fingerprints under a dated comment. Nothing else is skipped.

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.**
  - A test method's name starts with the ID(s) without hyphens and carries one `@Tag` per ID. The uppercase prefix tokens must equal the tag set exactly (TraceabilityIT rule 4).
  - An untagged `@Test` is forbidden.
  - IDs used in Java here: `RGW-API-03`, `RGW-API-08`, `RGW-WEB-01`.
- **Requirement IDs in web tests.** `web/` is not scanned by the traceability check. Each spec title still starts with the ID without hyphens (`RGWWEB02 …`), so the evidence can name it.
- **Implements markers.**
  - Each new web source file that implements a row carries a first-line `// implements: RGW-WEB-0n` comment (`# implements:` in nginx, shell and Dockerfile files).
  - The `web` job in `ci.yml` carries `# implements: RGW-WEB-01`. The traceability check scans that file, and it already knows the ID.
  - Add IDs to an existing Java `@Implements`; never remove any.
- **Angular style.**
  - Standalone components only, `ChangeDetectionStrategy.OnPush`, signals for state, and `inject()` instead of constructor parameters.
  - Selector prefix `app`. Templates use interpolation only.
  - No `console`, no `innerHTML`, no `bypassSecurityTrust*`.
- **No new dependency** beyond the pinned list in Task 2. No `zone.js`, no state library, no generated HTTP client.

### Architecture rules

- `core/` holds code shared across features; `features/` holds one folder per screen area. Nothing under `core/` imports from `features/`.
- Only `ComplyApi` builds API URLs. Only `FirebaseIdentityClient` imports `firebase/*`; everything else goes through `IDENTITY_CLIENT`.
- No token or `Me` value is ever written to `localStorage`, `sessionStorage`, IndexedDB, cookies, the URL or the console.
- The browser decides nothing on authorization. The server's 401 and 403 responses drive every outcome.

### Safety

- **Network.**
  - No test contacts any host other than `localhost`. Playwright fakes every external call with `page.route`. Fake origins use `.example.test`, and the fake API origin is `http://localhost:9`, which nothing listens on.
  - `npm` and `docker build` fetch packages and base images. That is install, not test.
- **Cloud.** The P5b deploy approval does not cover this plan. No `terraform`, no `gcloud`, no GCP authentication, no image push, no deploy. The Terraform for `comply-web` and `COMPLY_WEB_ORIGINS` is RGW-5.
- **Credentials.** Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Fakes are the literal strings `fake-api-key`, `operators-e2e` and generated fake JWTs. New gitleaks allowlist entries need a human decision.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched. `web/src` and `web/Dockerfile` are different paths. The root `Readme.md` is not edited.
- **`.github/workflows/ci.yml` is append-only.** Task 7 adds lines after the last line and changes nothing above them (`DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile` and the existing job tests must still pass).
- **Git.**
  - Make local commits for each task on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path, or by `web/<folder>` where a task says so. Never stage `infra/terraform/env/*/.terraform.lock.hcl`, `.claude/settings.json`, `.superpowers/`, `ops/p5b/__pycache__/`, `web/node_modules/`, `web/dist/`, `web/.angular/`, `web/playwright-report/` or `web/test-results/`.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own (the command guard refuses compound git commands).
- **Never weaken a test (PROC-04).** This plan changes no existing assertion. Any change to an existing test is reported by the task and listed in the evidence (Task 8).
- **Shell.** Never `cd` in a command. Run npm with `npm --prefix web …` and npx with `npx --prefix web …` from the worktree root. For a tool that must run inside `web/` (`ng new`, `ng add`), write a two-line script to the session scratchpad (`cd <absolute web path>` then the command) and run it with `zsh <script path>`. Use literal paths, never shell variables, inside paths.
- **Code blocks** show each file in full, exactly as it was verified in the spike. Copy them verbatim.

### Build commands

Run from the worktree root. Check `pgrep -fl java | grep plexus-classworlds` first, and never run two Maven builds at once.

- Java normal: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-1`
- Java gate (Task 8 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-2 -Dcomply.gate=true`
- Java single IT: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=WebOriginsApiIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
- Java single unit test: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=CiWorkflowTest -Dsurefire.failIfNoSpecifiedTests=false`
- Web, all from the worktree root:
  - `npm --prefix web ci`
  - `npm --prefix web run api:check`
  - `npm --prefix web run lint`
  - `npm --prefix web run lint:rules`
  - `npm --prefix web test`
  - `npm --prefix web run build`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`
- Docker and Playwright need the sandbox off (`dangerouslyDisableSandbox: true`) in this harness.
- Run the full Java build once, at the end of Tasks 1, 7 and 8 only. Web-only tasks run the web commands their steps list.

### Fixed values

- Settings (container environment, and `/config.json` keys):
  - `COMPLY_API_ORIGIN` → `apiOrigin`, pattern `^(https://[a-z0-9.-]+|http://localhost)(:[0-9]{1,5})?$`
  - `COMPLY_FIREBASE_API_KEY` → `firebaseApiKey`, pattern `^[A-Za-z0-9_-]{1,128}$`
  - `COMPLY_OPERATOR_TENANT_ID` → `operatorTenantId`, pattern `^[A-Za-z0-9_-]{1,128}$`
- Headers on every response: the CSP of D4, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`.
- Cache rules:
  - `index.html` and app routes: `no-cache`;
  - files named `<name>-<8 uppercase letters or digits>.js|css`: `public, max-age=31536000, immutable`;
  - `/config.json`: `no-store`;
  - any other existing file: `no-cache`;
  - any missing file with an extension: 404.
- Image: nginx user 101, port 8080, `ENV NGINX_ENVSUBST_FILTER=^COMPLY_`.
- Routes: `/sign-in` (open), `/` (guarded, `HomePage`), `**` → `/`.
- Sign-in messages:
  - failed sign-in or 401: "Sign-in failed. Check your email and password.";
  - 403: "This account cannot use the operator workspace.";
  - status 0: "Cannot reach the service. Check your connection.";
  - 5xx: "The service is unavailable. Try again shortly."
- Budgets: initial `700kB` warning, `1MB` error; any component style `4kB` warning, `8kB` error.
- Playwright: port 8081, image tag `comply-web:e2e`, fake API `http://localhost:9`, fake tenant `operators-e2e`.

---

### Task 1: The RGW-1 carry items (CORS on 401, summary-only parameters)

**Files:**
- Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/WebOriginsApiIT.java` (one new test after `RGWAPI08_requestsWithoutAnOriginAreUnaffected`)
- Modify: `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml:80-83` (the `listAiProposals` parameters)
- Modify: `platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminCatalogContractIT.java` (class `@Implements`, one new test)

**Interfaces:**
- Consumes: the existing `WebOriginsApiIT.send(String method, String path, String... headers)`, `ALLOWED`; `AdminCatalogContractIT.document()`.
- Produces: the edited `admin-catalog.yaml`. Task 3 generates the web types from it, so the descriptions appear as JSDoc in `types.gen.ts`.

- [ ] **Step 1: Write the CORS 401 test**

Add to `WebOriginsApiIT`, after the last test:

```java
    @Test
    @Tag("RGW-API-08")
    void RGWAPI08_anAllowedOriginsUnauthorizedResponseKeepsTheAllowOriginHeader() throws Exception {
        HttpResponse<String> noToken = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", ALLOWED);
        HttpResponse<String> badToken = send("GET", "/v1/admin/catalog-drafts?limit=1", "Origin", ALLOWED,
                "Authorization", "Bearer test:not-a-token");

        for (HttpResponse<String> unauthorized : List.of(noToken, badToken)) {
            assertThat(unauthorized.statusCode()).isEqualTo(401);
            assertThat(unauthorized.headers().firstValue("Content-Type")).hasValueSatisfying(
                    type -> assertThat(type).startsWith("application/problem+json"));
            // The browser can read the 401 only if the CORS header survives authentication.
            assertThat(unauthorized.headers().firstValue("Access-Control-Allow-Origin")).contains(ALLOWED);
            assertThat(unauthorized.headers().firstValue("Access-Control-Allow-Credentials")).isEmpty();
        }
    }
```

Add `import java.util.List;` if it is not already imported.

- [ ] **Step 2: Run it**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-api -am verify -Dit.test=WebOriginsApiIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
Expected: PASS, 4 tests. This test pins existing behaviour (CORS at +15 runs before authentication at +30, and `BearerAuthenticationFilter` writes the 401 without resetting the response), so it passes the first time.

If it fails, do not change the filter order. Stop and report the headers that were returned.

- [ ] **Step 3: Write the failing contract test**

In `AdminCatalogContractIT`, change the class marker to `@Implements({"TEST-17", "RGW-API-03"})` and add:

```java
    @Test
    @Tag("RGW-API-03")
    void RGWAPI03_summaryOnlyParametersSayTheyApplyOnlyWithViewSummary() throws IOException {
        JsonNode parameters = document().at("/paths/~1v1~1admin~1catalog-drafts~1{draftId}~1ai-proposals/get/parameters");

        assertThat(parameters.size()).isEqualTo(5);
        assertThat(parameters.get(1).path("name").asText()).isEqualTo("view");
        assertThat(parameters.get(1).path("description").asText())
                .contains("Without view", "status, cursor and limit are ignored");
        for (int i = 2; i < 5; i++) {
            assertThat(parameters.get(i).path("description").asText()).as("parameter %d", i)
                    .startsWith("Only with view=summary.");
        }
        assertThat(parameters.get(2).path("name").asText()).isEqualTo("status");
        assertThat(parameters.get(3).path("$ref").asText()).isEqualTo("#/components/parameters/cursor");
        assertThat(parameters.get(4).path("$ref").asText()).isEqualTo("#/components/parameters/limit");
    }
```

- [ ] **Step 4: Run it and watch it fail**

Run the single-IT command with `-Dit.test=AdminCatalogContractIT`.
Expected: FAIL in `RGWAPI03_summaryOnlyParametersSayTheyApplyOnlyWithViewSummary`, because the `view` description is empty. The other tests in the class pass.

- [ ] **Step 5: Add the descriptions**

In `admin-catalog.yaml`, under `/v1/admin/catalog-drafts/{draftId}/ai-proposals` → `get` → `parameters`, replace these four lines:

```yaml
        - {name: view, in: query, required: false, schema: {const: summary}}
        - {name: status, in: query, required: false, schema: {enum: [AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED]}}
        - {$ref: '#/components/parameters/cursor'}
        - {$ref: '#/components/parameters/limit'}
```

with:

```yaml
        - name: view
          in: query
          required: false
          description: summary returns a page of proposal summaries. Without view, every proposal is returned with its document, and status, cursor and limit are ignored.
          schema: {const: summary}
        - name: status
          in: query
          required: false
          description: Only with view=summary. Keeps proposals in this status.
          schema: {enum: [AI_PROPOSED, VERIFIER_FAILED, ACCEPTED, REJECTED]}
        - $ref: '#/components/parameters/cursor'
          description: Only with view=summary. The nextCursor of the previous page.
        - $ref: '#/components/parameters/limit'
          description: Only with view=summary. Page size, 1 to 100 (default 25).
```

Nothing else in the file changes. The shared `cursor` and `limit` components keep no description, because the draft list uses them too.

- [ ] **Step 6: Run the contract tests**

Run the single-IT command with `-Dit.test=AdminCatalogContractIT`.
Expected: PASS, all tests. The existing `assertMatches` checks of real responses and the path count of 10 are unchanged.

- [ ] **Step 7: Run the full Java build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-1`
Expected: BUILD SUCCESS. RGW-WEB-01..03 are not yet due (phase RGW-1), and this plan names them (rule 7).

- [ ] **Step 8: Commit**

```bash
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/WebOriginsApiIT.java
git add platform/comply-api/src/main/resources/openapi/admin-catalog.yaml
git add platform/comply-api/src/test/java/io/github/mjh5153/comply/runtime/api/AdminCatalogContractIT.java
git commit -m "Pin CORS headers on 401 and mark the summary-only proposal parameters"
```

---

### Task 2: The Angular workspace, pinned versions and the lint rules

**Files:**
- Create (with `ng new`, then edited): `web/package.json`, `web/package-lock.json`, `web/angular.json`, `web/tsconfig.json`, `web/tsconfig.app.json`, `web/tsconfig.spec.json`, `web/.editorconfig`, `web/.prettierrc`, `web/.gitignore`, `web/.vscode/*`, `web/public/favicon.ico`, `web/src/**` (the default app, replaced in Task 5)
- Create (with `ng add angular-eslint`, then replaced): `web/eslint.config.js`
- Create: `web/.nvmrc`, `web/README.md`, `web/lint-fixtures/unsafe.ts`, `web/lint-fixtures/unsafe.html`, `web/scripts/check-lint-rules.mjs`
- Delete: `web/src/app/app.spec.ts`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - npm scripts `build`, `test`, `lint`, `lint:rules`, `api:generate`, `api:check`, `e2e:image` and `e2e`. Later tasks add the files that `api:*` and `e2e*` need.
  - the lint message `Render text with interpolation; raw HTML sinks are not allowed in comply-web.`;
  - the Angular project name `web`, so the build output is `web/dist/web/browser`.

- [ ] **Step 1: Re-check the versions against the official release pages**

Before installing anything, read:
- https://angular.dev/reference/releases
- https://nodejs.org/en/about/previous-releases
- the Firebase JS SDK release notes (https://firebase.google.com/support/release-notes/js)

Check three things:
- Angular 22 is in active or LTS support.
- Node 26 is Active LTS.
- `firebase@13.4.0` is a published release that is not deprecated.

Write a short note for the evidence (each page, the date read, the support status found). If any pinned version is out of support or missing, stop and report it. Do not pick a different version.

- [ ] **Step 2: Scaffold the workspace**

Write `/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw2-scaffold.sh` (use the session scratchpad if this one is gone):

```sh
cd /Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan
npx -y @angular/cli@22.3.0 new web --directory web --skip-git --style=scss --ssr=false --routing --defaults --package-manager=npm
cd web
npx ng add angular-eslint@22.8.0 --skip-confirmation
npm install --save-exact @angular/material@22.3.2 @angular/cdk@22.3.2 firebase@13.4.0
npm install --save-exact -D @hey-api/openapi-ts@0.99.0 @playwright/test@1.65.2
```

Run it with `zsh <script path>`.
Expected: `web/` exists with an `angular.json` whose project is named `web`. No `.git` folder is created inside `web/`. npm may print `allow-scripts` warnings for packages such as `protobufjs`. Do not approve any script.

Then delete the default test: `rm web/src/app/app.spec.ts`.

- [ ] **Step 3: Pin every version exactly**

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
    "e2e": "playwright test"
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

Run: `npm --prefix web install --no-audit --no-fund`
Expected: the lockfile updates. `node -p "require('./web/package-lock.json').packages[''].dependencies"` prints exactly the pinned versions, with no `^` or `~`.

Write `web/.nvmrc`:

```
26.14.0
```

Append to `web/.gitignore` (keep the generated lines):

```gitignore

# Playwright and the Angular build cache
/playwright-report
/test-results
/.angular
```

Replace `web/README.md` with:

```markdown
# comply-web

The operator workspace for Comply (Rule Governance Workbench). Angular 22, served by unprivileged nginx.
Design: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md`.

Run from the repository root with `npm --prefix web <script>` (Node from `.nvmrc`):

| Script | What it does |
|---|---|
| `ci` | Install exactly what `package-lock.json` pins |
| `run api:generate` | Regenerate `src/app/core/api/generated` from `platform/comply-api/src/main/resources/openapi/admin-catalog.yaml` |
| `run api:check` | Fail if the generated types are out of date |
| `run lint` / `run lint:rules` | Lint the app; prove the raw-HTML lint rules still fire on `lint-fixtures/` |
| `test` | Unit tests (Vitest through `ng test`) |
| `run build` | Production build into `dist/web/browser` |
| `run e2e:image` / `run e2e` | Build the nginx image `comply-web:e2e`; run Playwright against it with every network call faked |

The image needs `COMPLY_API_ORIGIN`, `COMPLY_FIREBASE_API_KEY` and `COMPLY_OPERATOR_TENANT_ID`; it refuses to start
without them. Nothing in this folder holds a real key or tenant.
```

- [ ] **Step 4: Set the build configuration**

Replace `web/angular.json` with the file below. Compared with the generated file:
- `inlineCritical: false` and `fonts: false` in production (D4);
- the initial warning budget is `700kB` (D14);
- the lint builder's patterns are set.

```json
{
  "$schema": "./node_modules/@angular/cli/lib/config/schema.json",
  "version": 1,
  "cli": {
    "packageManager": "npm",
    "schematicCollections": [
      "angular-eslint"
    ]
  },
  "newProjectRoot": "projects",
  "projects": {
    "web": {
      "projectType": "application",
      "schematics": {
        "@schematics/angular:component": {
          "style": "scss"
        }
      },
      "root": "",
      "sourceRoot": "src",
      "prefix": "app",
      "architect": {
        "build": {
          "builder": "@angular/build:application",
          "options": {
            "browser": "src/main.ts",
            "tsConfig": "tsconfig.app.json",
            "inlineStyleLanguage": "scss",
            "assets": [
              {
                "glob": "**/*",
                "input": "public"
              }
            ],
            "styles": [
              "src/styles.scss"
            ]
          },
          "configurations": {
            "production": {
              "budgets": [
                {
                  "type": "initial",
                  "maximumWarning": "700kB",
                  "maximumError": "1MB"
                },
                {
                  "type": "anyComponentStyle",
                  "maximumWarning": "4kB",
                  "maximumError": "8kB"
                }
              ],
              "outputHashing": "all",
              "optimization": {
                "scripts": true,
                "styles": {
                  "minify": true,
                  "inlineCritical": false
                },
                "fonts": false
              }
            },
            "development": {
              "optimization": false,
              "extractLicenses": false,
              "sourceMap": true
            }
          },
          "defaultConfiguration": "production"
        },
        "serve": {
          "builder": "@angular/build:dev-server",
          "configurations": {
            "production": {
              "buildTarget": "web:build:production"
            },
            "development": {
              "buildTarget": "web:build:development"
            }
          },
          "defaultConfiguration": "development"
        },
        "test": {
          "builder": "@angular/build:unit-test"
        },
        "lint": {
          "builder": "@angular-eslint/builder:lint",
          "options": {
            "lintFilePatterns": [
              "src/**/*.ts",
              "src/**/*.html"
            ]
          }
        }
      }
    }
  }
}
```

- [ ] **Step 5: Write the lint fixtures (they must fail lint)**

`web/lint-fixtures/unsafe.ts`:

```ts
// Not built or shipped: scripts/check-lint-rules.mjs lints this file and expects one error per marked line.
import { inject } from '@angular/core';
import { DomSanitizer } from '@angular/platform-browser';

export function sinks(element: HTMLElement, value: string): void {
  inject(DomSanitizer).bypassSecurityTrustHtml(value); // unsafe: bypassSecurityTrust*
  element.innerHTML = value; // unsafe: innerHTML
  element.insertAdjacentHTML('beforeend', value); // unsafe: insertAdjacentHTML
  document.write(value); // unsafe: document.write
}
```

`web/lint-fixtures/unsafe.html`:

```html
<!-- Not built or shipped: scripts/check-lint-rules.mjs expects one error per marked line. -->
<div [innerHTML]="value"></div><!-- unsafe: innerHTML binding -->
<div [innerHtml]="value"></div><!-- unsafe: innerHtml binding -->
<p>{{ value }}</p>
```

- [ ] **Step 6: Write the fixture check**

`web/scripts/check-lint-rules.mjs`:

```js
// implements: RGW-WEB-01
// Proves the raw-HTML lint rules fire: each line of lint-fixtures marked "unsafe:" must get exactly one
// no-restricted-syntax error, and no other line may get one. The fixtures are outside ng lint's file patterns.
import { readFileSync } from 'node:fs';
import { ESLint } from 'eslint';

const FIXTURES = ['lint-fixtures/unsafe.ts', 'lint-fixtures/unsafe.html'];
const MESSAGE = 'Render text with interpolation; raw HTML sinks are not allowed in comply-web.';

const expected = FIXTURES.flatMap((file) =>
  readFileSync(file, 'utf8')
    .split('\n')
    .flatMap((line, index) => (line.includes('unsafe:') ? [`${file}:${index + 1}`] : [])),
);
const results = await new ESLint({ ignore: false }).lintFiles(FIXTURES);
const actual = results.flatMap((result) =>
  result.messages
    .filter((m) => m.ruleId === 'no-restricted-syntax' && m.message === MESSAGE)
    .map((m) => `${FIXTURES.find((file) => result.filePath.endsWith(file))}:${m.line}`),
);
const missing = expected.filter((hit) => !actual.includes(hit));
const extra = actual.filter((hit) => !expected.includes(hit));
if (expected.length !== 6 || missing.length > 0 || extra.length > 0 || actual.length !== expected.length) {
  console.error(`Lint rules did not match the fixtures. Missing: ${missing.join(', ') || 'none'}. ` +
    `Unexpected: ${extra.join(', ') || 'none'}. Marked lines: ${expected.length} (want 6).`);
  process.exitCode = 1;
} else {
  console.log('Lint rules reject all 6 raw-HTML sinks in lint-fixtures.');
}
```

Run: `npm --prefix web run lint:rules`
Expected: FAIL with "Lint rules did not match the fixtures. Missing: …", listing all six lines, because the generated `eslint.config.js` has no such rules yet.

- [ ] **Step 7: Write the lint configuration**

Replace `web/eslint.config.js` with:

```js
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
      'no-console': 'error',
      'no-restricted-syntax': [
        'error',
        { selector: "Identifier[name=/^bypassSecurityTrust/]", message: UNSAFE_HTML_MESSAGE },
        { selector: "Identifier[name=/^(innerHTML|outerHTML)$/]", message: UNSAFE_HTML_MESSAGE },
        { selector: "Identifier[name='insertAdjacentHTML']", message: UNSAFE_HTML_MESSAGE },
        { selector: "MemberExpression[property.name='write'][object.name='document']", message: UNSAFE_HTML_MESSAGE },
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

- [ ] **Step 8: Run the lint checks and the build**

Run each from the worktree root:
- `npm --prefix web run lint:rules`. Expected: `Lint rules reject all 6 raw-HTML sinks in lint-fixtures.`
- `npm --prefix web run lint`. Expected: `All files pass linting.`
- `npm --prefix web run build`. Expected: `Application bundle generation complete.` with no budget warning.

Then prove the check can fail: temporarily delete the `insertAdjacentHTML` selector object from `eslint.config.js` and run `npm --prefix web run lint:rules`.
Expected: FAIL with `Missing: lint-fixtures/unsafe.ts:8`. Restore the file exactly, and run the check again: pass. Record both outputs in the task report.

- [ ] **Step 9: Commit**

Check `git status --short web` first: `node_modules/`, `dist/` and `.angular/` must not appear.

```bash
git add web/package.json
git add web/package-lock.json
git add web/angular.json
git add web/tsconfig.json
git add web/tsconfig.app.json
git add web/tsconfig.spec.json
git add web/.editorconfig
git add web/.prettierrc
git add web/.gitignore
git add web/.nvmrc
git add web/.vscode
git add web/public
git add web/src
git add web/README.md
git add web/eslint.config.js
git add web/lint-fixtures
git add web/scripts/check-lint-rules.mjs
git commit -m "Scaffold the comply-web Angular workspace with pinned versions and raw-HTML lint rules"
```

---

### Task 3: Runtime configuration, generated API types, the API wrapper and error mapping

**Files:**
- Create: `web/openapi-ts.config.mjs`, `web/scripts/check-api.mjs`
- Create (generated): `web/src/app/core/api/generated/index.ts`, `web/src/app/core/api/generated/types.gen.ts`
- Create: `web/src/app/core/config/app-config.ts`, `web/src/app/core/config/app-config.spec.ts`
- Create: `web/src/app/core/api/me.ts`, `web/src/app/core/api/comply-api.ts`
- Create: `web/src/app/core/errors/ui-error.ts`, `web/src/app/core/errors/ui-error.spec.ts`

**Interfaces:**
- Consumes: Task 1's `admin-catalog.yaml`; Task 2's scripts and lint config (which ignores `src/app/core/api/generated`).
- Produces:
  - `interface AppConfig { apiOrigin: string; firebaseApiKey: string; operatorTenantId: string }`, `APP_CONFIG: InjectionToken<AppConfig>`, `ORIGIN_PATTERN`, `IDENTIFIER_PATTERN`, `parseAppConfig(value: unknown): AppConfig`, `loadAppConfig(fetchFn?: typeof fetch): Promise<AppConfig>`
  - `interface Me { tenantId; subjectRef; roles: readonly string[]; tenantStatus }`
  - `@Injectable({providedIn:'root'}) class ComplyApi { me(): Observable<Me>; listDrafts(query?): Observable<ListDraftsResponse> }`
  - `type UiErrorKind`, `interface UiError { kind; message }`, `toUiError(error: unknown): UiError`
  - the generated types, imported from `'../api/generated'` (for example `Problem`, `ListDraftsData`, `ListDraftsResponse`)

- [ ] **Step 1: Configure the generator and its check**

`web/openapi-ts.config.mjs`:

```js
// implements: RGW-WEB-01
/** @type {import('@hey-api/openapi-ts').UserConfig} */
export default {
  input: '../platform/comply-api/src/main/resources/openapi/admin-catalog.yaml',
  output: 'src/app/core/api/generated',
  plugins: ['@hey-api/typescript'],
};
```

`web/scripts/check-api.mjs`:

```js
// implements: RGW-WEB-01
// Regenerates the API types from admin-catalog.yaml into a temporary folder and fails if they differ from the
// committed src/app/core/api/generated. Fix a failure with `npm run api:generate` and commit the result.
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createClient } from '@hey-api/openapi-ts';
import config from '../openapi-ts.config.mjs';

const committed = 'src/app/core/api/generated';
const fresh = mkdtempSync(join(tmpdir(), 'comply-api-check-'));
try {
  await createClient({ ...config, output: fresh, logs: { level: 'silent' } });
  const names = (dir) => readdirSync(dir).sort();
  const expected = names(fresh);
  const actual = names(committed);
  const stale = [...new Set([...expected, ...actual])].filter(
    (name) =>
      !expected.includes(name) ||
      !actual.includes(name) ||
      readFileSync(join(fresh, name), 'utf8') !== readFileSync(join(committed, name), 'utf8'),
  );
  if (stale.length > 0) {
    console.error(`Generated API types are out of date: ${stale.join(', ')}. Run npm run api:generate.`);
    process.exitCode = 1;
  } else {
    console.log('Generated API types match admin-catalog.yaml.');
  }
} finally {
  rmSync(fresh, { recursive: true, force: true });
}
```

Run: `npm --prefix web run api:check`
Expected: FAIL with `Generated API types are out of date: …`, because nothing has been generated yet.

- [ ] **Step 2: Generate and check**

Run: `npm --prefix web run api:generate`, then `npm --prefix web run api:check`.
Expected:
- `web/src/app/core/api/generated/` holds `index.ts` and `types.gen.ts`;
- the check prints `Generated API types match admin-catalog.yaml.`;
- `grep -n 'Only with view=summary' web/src/app/core/api/generated/types.gen.ts` shows the three Task 1 descriptions.

Prove that drift is caught. Append the line `// drift` to `types.gen.ts` and run the check.
Expected: FAIL naming `types.gen.ts`. Run `api:generate` again and check again: pass.

- [ ] **Step 3: Write the config tests**

`web/src/app/core/config/app-config.spec.ts`:

```ts
import { loadAppConfig, parseAppConfig } from './app-config';

const VALID = { apiOrigin: 'https://api.example.test', firebaseApiKey: 'fake-api-key', operatorTenantId: 'operators-1a2b' };

describe('app config', () => {
  it('RGWWEB03 accepts https origins and localhost only', () => {
    expect(parseAppConfig(VALID)).toEqual(VALID);
    expect(parseAppConfig({ ...VALID, apiOrigin: 'http://localhost:8080' }).apiOrigin).toBe('http://localhost:8080');
    for (const apiOrigin of [
      'http://api.example.test',
      'https://api.example.test/',
      'https://api.example.test/v1',
      "https://a.test; script-src 'unsafe-inline'",
      'javascript:alert(1)',
    ]) {
      expect(() => parseAppConfig({ ...VALID, apiOrigin })).toThrow('apiOrigin');
    }
  });

  it('RGWWEB03 rejects malformed identifiers and non-objects', () => {
    expect(() => parseAppConfig({ ...VALID, firebaseApiKey: 'a"b' })).toThrow('firebaseApiKey');
    expect(() => parseAppConfig({ ...VALID, operatorTenantId: '' })).toThrow('operatorTenantId');
    expect(() => parseAppConfig(null)).toThrow('not an object');
    expect(() => parseAppConfig([VALID])).toThrow('not an object');
  });

  it('RGWWEB03 loads /config.json without the HTTP cache', async () => {
    const fetchFn = vi.fn().mockResolvedValue(new Response(JSON.stringify(VALID), { status: 200 }));
    await expect(loadAppConfig(fetchFn)).resolves.toEqual(VALID);
    expect(fetchFn).toHaveBeenCalledWith('/config.json', { cache: 'no-store' });
    fetchFn.mockResolvedValue(new Response('', { status: 404 }));
    await expect(loadAppConfig(fetchFn)).rejects.toThrow('404');
  });
});
```

Run: `npm --prefix web test`
Expected: FAIL, because `./app-config` cannot be resolved.

- [ ] **Step 4: Write the config**

`web/src/app/core/config/app-config.ts`:

```ts
// implements: RGW-WEB-02, RGW-WEB-03
import { InjectionToken } from '@angular/core';

/** Settings comply-web serves at /config.json from its environment, so one image serves every environment. */
export interface AppConfig {
  readonly apiOrigin: string;
  readonly firebaseApiKey: string;
  readonly operatorTenantId: string;
}

export const APP_CONFIG = new InjectionToken<AppConfig>('APP_CONFIG');

/** https origins anywhere; plain http only for localhost (local runs and Playwright). No path, no trailing slash. */
export const ORIGIN_PATTERN = /^(https:\/\/[a-z0-9.-]+|http:\/\/localhost)(:[0-9]{1,5})?$/;
export const IDENTIFIER_PATTERN = /^[A-Za-z0-9_-]{1,128}$/;

export function parseAppConfig(value: unknown): AppConfig {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    throw new Error('config.json is not an object');
  }
  const fields = value as Record<string, unknown>;
  return {
    apiOrigin: field(fields, 'apiOrigin', ORIGIN_PATTERN),
    firebaseApiKey: field(fields, 'firebaseApiKey', IDENTIFIER_PATTERN),
    operatorTenantId: field(fields, 'operatorTenantId', IDENTIFIER_PATTERN),
  };
}

function field(fields: Record<string, unknown>, name: string, pattern: RegExp): string {
  const value = fields[name];
  if (typeof value !== 'string' || !pattern.test(value)) {
    throw new Error(`config.json ${name} is missing or malformed`);
  }
  return value;
}

export async function loadAppConfig(fetchFn: typeof fetch = fetch): Promise<AppConfig> {
  const response = await fetchFn('/config.json', { cache: 'no-store' });
  if (!response.ok) {
    throw new Error(`config.json returned ${response.status}`);
  }
  return parseAppConfig(await response.json());
}
```

Run: `npm --prefix web test`
Expected: PASS, 3 tests.

- [ ] **Step 5: Write the error-mapping tests**

`web/src/app/core/errors/ui-error.spec.ts`:

```ts
import { HttpErrorResponse } from '@angular/common/http';
import { toUiError } from './ui-error';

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

  it('RGWWEB02 falls back to the status for unknown codes and never shows server text', () => {
    const mapped = toUiError(failure(503, { code: 'SOMETHING_NEW', detail: 'stack trace here' }));
    expect(mapped).toEqual({ kind: 'unavailable', message: 'The service is unavailable. Try again shortly.' });
    expect(toUiError(failure(0)).kind).toBe('network');
    expect(toUiError(failure(401)).kind).toBe('signedOut');
    expect(toUiError(failure(422)).kind).toBe('invalid');
    expect(toUiError(new Error('boom')).kind).toBe('unavailable');
  });
});
```

Run: `npm --prefix web test`
Expected: FAIL, because `./ui-error` cannot be resolved.

- [ ] **Step 6: Write the error mapping**

`web/src/app/core/errors/ui-error.ts`:

```ts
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
  const byCode = code === undefined ? undefined : BY_CODE[code as NonNullable<Problem['code']>];
  return ui(byCode ?? byStatus(error.status));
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

Run: `npm --prefix web test`
Expected: PASS, 6 tests.

- [ ] **Step 7: Write the API wrapper**

`web/src/app/core/api/me.ts`:

```ts
/**
 * GET /v1/me. This route is not in admin-catalog.yaml; the type mirrors
 * platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/MeResponse.java.
 */
export interface Me {
  readonly tenantId: string;
  readonly subjectRef: string;
  readonly roles: readonly string[];
  readonly tenantStatus: string;
}
```

Check the fields against `platform/comply-api/src/main/java/io/github/mjh5153/comply/runtime/api/dto/MeResponse.java`. If they differ, stop and report it.

`web/src/app/core/api/comply-api.ts`:

```ts
import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import type { Observable } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import type { ListDraftsData, ListDraftsResponse } from './generated';
import type { Me } from './me';

/**
 * Typed calls to comply-api. Paths and shapes come from the generated types (src/app/core/api/generated), so a
 * changed path or field in admin-catalog.yaml fails compilation here. Later phases add one method per operation.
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
```

No unit test is written for `ComplyApi` here. It has no logic beyond URL building, the interceptor tests in Task 4 exercise it, and Playwright exercises it in Task 6.

- [ ] **Step 8: Run the web checks**

Run: `npm --prefix web run api:check`, `npm --prefix web run lint`, `npm --prefix web test`, `npm --prefix web run build`.
Expected: all pass, with 6 unit tests.

- [ ] **Step 9: Commit**

```bash
git add web/openapi-ts.config.mjs
git add web/scripts/check-api.mjs
git add web/src/app/core/api
git add web/src/app/core/config
git add web/src/app/core/errors
git commit -m "Generate the admin API types, check they are current, and map API errors to operator messages"
```

---

### Task 4: Sign-in, the identity client, the auth interceptor and the guard

**Files:**
- Create: `web/src/app/core/auth/identity-client.ts`, `firebase-identity-client.ts`, `auth.service.ts`, `auth.interceptor.ts`, `auth.interceptor.spec.ts`, `signed-in.guard.ts`, `signed-in.guard.spec.ts`, `sign-in-page.ts`, `sign-in-page.html`, `sign-in-page.scss`, `sign-in-page.spec.ts` (all under `web/src/app/core/auth/`)

**Interfaces:**
- Consumes: `APP_CONFIG`/`AppConfig`, `ComplyApi.me()`, `Me` (Task 3).
- Produces:
  - `interface IdentityClient { signIn(email, password): Promise<void>; idToken(forceRefresh: boolean): Promise<string | null>; signOut(): Promise<void> }`, `IDENTITY_CLIENT: InjectionToken<IdentityClient>`
  - `class FirebaseIdentityClient implements IdentityClient`, provided by Task 5's `appConfig`
  - `@Injectable({providedIn:'root'}) class AuthService { readonly me: Signal<Me | null>; readonly signedIn: Signal<boolean>; signIn(email, password): Promise<void>; signOut(): Promise<void>; idToken(forceRefresh): Promise<string | null> }`
  - `authInterceptor: HttpInterceptorFn`
  - `signedInGuard: CanActivateFn`, `safeReturnUrl(value: string | null): string`
  - `SignInPage` (standalone component, selector `app-sign-in-page`), `signInMessage(failure: unknown): string`

- [ ] **Step 1: Write the identity interface**

`web/src/app/core/auth/identity-client.ts`:

```ts
// implements: RGW-WEB-02
import { InjectionToken } from '@angular/core';

/** The sign-in provider, behind an interface so services and the interceptor are tested without Firebase. */
export interface IdentityClient {
  signIn(email: string, password: string): Promise<void>;
  /** The current ID token, or null when nobody is signed in. Never stored by the caller. */
  idToken(forceRefresh: boolean): Promise<string | null>;
  signOut(): Promise<void>;
}

export const IDENTITY_CLIENT = new InjectionToken<IdentityClient>('IDENTITY_CLIENT');
```

- [ ] **Step 2: Write the interceptor tests**

`web/src/app/core/auth/auth.interceptor.spec.ts`:

```ts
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
  signIn = () => Promise.resolve();
  idToken(forceRefresh: boolean): Promise<string | null> {
    this.requests.push(forceRefresh);
    return Promise.resolve(forceRefresh ? 'fresh-token' : 'cached-token');
  }
  signOut(): Promise<void> {
    this.signedOut = true;
    return Promise.resolve();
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

  it('RGWWEB02 passes other errors through without a retry', async () => {
    const result = firstValueFrom(http.get(`${API}/v1/me`));
    await flushMicrotasks();
    backend.expectOne(`${API}/v1/me`).flush(null, { status: 403, statusText: 'Forbidden' });
    await expect(result).rejects.toMatchObject({ status: 403 });
    expect(identity.requests).toEqual([false]);
  });
});
```

Run: `npm --prefix web test`
Expected: FAIL, because `./auth.interceptor` and `./auth.service` cannot be resolved.

- [ ] **Step 3: Write the service and the interceptor**

`web/src/app/core/auth/auth.service.ts`:

```ts
// implements: RGW-WEB-02
import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { ComplyApi } from '../api/comply-api';
import type { Me } from '../api/me';
import { IDENTITY_CLIENT } from './identity-client';

/** Who is signed in, as the API sees it. The ID token itself is never held here. */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly identity = inject(IDENTITY_CLIENT);
  private readonly api = inject(ComplyApi);
  private readonly current = signal<Me | null>(null);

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

  async signOut(): Promise<void> {
    this.current.set(null);
    await this.identity.signOut();
  }
}
```

`web/src/app/core/auth/auth.interceptor.ts`:

```ts
// implements: RGW-WEB-02
import { HttpErrorResponse, type HttpInterceptorFn } from '@angular/common/http';
import { inject } from '@angular/core';
import { Router } from '@angular/router';
import { catchError, from, switchMap, throwError } from 'rxjs';
import { APP_CONFIG } from '../config/app-config';
import { AuthService } from './auth.service';

/**
 * Adds the ID token to calls to the API origin only. On a 401 it refreshes the token once and retries; a second 401
 * ends the session and opens sign-in.
 */
export const authInterceptor: HttpInterceptorFn = (request, next) => {
  const apiOrigin = inject(APP_CONFIG).apiOrigin;
  if (!request.url.startsWith(apiOrigin + '/')) {
    return next(request);
  }
  const auth = inject(AuthService);
  const router = inject(Router);
  const send = (forceRefresh: boolean) =>
    from(auth.idToken(forceRefresh)).pipe(
      switchMap((token) =>
        next(token === null ? request : request.clone({ setHeaders: { Authorization: `Bearer ${token}` } })),
      ),
    );
  return send(false).pipe(
    catchError((first: unknown) => {
      if (!isUnauthorized(first)) {
        return throwError(() => first);
      }
      return send(true).pipe(
        catchError((second: unknown) => {
          if (isUnauthorized(second)) {
            const returnUrl = router.url;
            void auth.signOut().then(() =>
              returnUrl.startsWith('/sign-in')
                ? undefined
                : router.navigate(['/sign-in'], { queryParams: { returnUrl } }),
            );
          }
          return throwError(() => second);
        }),
      );
    }),
  );
};

function isUnauthorized(error: unknown): boolean {
  return error instanceof HttpErrorResponse && error.status === 401;
}
```

Run: `npm --prefix web test`
Expected: PASS, 10 tests.

- [ ] **Step 4: Write the guard and sign-in tests**

`web/src/app/core/auth/signed-in.guard.spec.ts`:

```ts
import { safeReturnUrl } from './signed-in.guard';

describe('safeReturnUrl', () => {
  it('RGWWEB02 keeps same-app paths and sends everything else home', () => {
    expect(safeReturnUrl('/drafts/1?state=VALIDATED')).toBe('/drafts/1?state=VALIDATED');
    for (const value of [null, '', 'drafts', '//evil.example.test', '/\\evil.example.test', 'https://evil.example.test']) {
      expect(safeReturnUrl(value)).toBe('/');
    }
  });
});
```

`web/src/app/core/auth/sign-in-page.spec.ts`:

```ts
import { HttpErrorResponse } from '@angular/common/http';
import { signInMessage } from './sign-in-page';

describe('signInMessage', () => {
  it('RGWWEB02 never says which part of the sign-in was wrong', () => {
    const generic = 'Sign-in failed. Check your email and password.';
    expect(signInMessage(new Error('auth/invalid-credential'))).toBe(generic);
    expect(signInMessage(new HttpErrorResponse({ status: 401 }))).toBe(generic);
    expect(signInMessage(new HttpErrorResponse({ status: 403 }))).toBe('This account cannot use the operator workspace.');
    expect(signInMessage(new HttpErrorResponse({ status: 0 }))).toBe('Cannot reach the service. Check your connection.');
    expect(signInMessage(new HttpErrorResponse({ status: 503 }))).toBe('The service is unavailable. Try again shortly.');
  });
});
```

Run: `npm --prefix web test`
Expected: FAIL, because `./signed-in.guard` and `./sign-in-page` cannot be resolved.

- [ ] **Step 5: Write the guard and the sign-in page**

`web/src/app/core/auth/signed-in.guard.ts`:

```ts
// implements: RGW-WEB-02
import { inject } from '@angular/core';
import { type CanActivateFn, Router } from '@angular/router';
import { AuthService } from './auth.service';

export const signedInGuard: CanActivateFn = (_route, state) =>
  inject(AuthService).signedIn() || inject(Router).createUrlTree(['/sign-in'], { queryParams: { returnUrl: state.url } });

/** Only same-app paths: "/x" but never "//host" or "/\host", so sign-in cannot redirect off the app. */
export function safeReturnUrl(value: string | null): string {
  return value !== null && /^\/(?![/\\])/.test(value) ? value : '/';
}
```

`web/src/app/core/auth/sign-in-page.ts`:

```ts
// implements: RGW-WEB-02
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { ActivatedRoute, Router } from '@angular/router';
import { toUiError } from '../errors/ui-error';
import { AuthService } from './auth.service';
import { safeReturnUrl } from './signed-in.guard';

@Component({
  selector: 'app-sign-in-page',
  imports: [ReactiveFormsModule, MatButtonModule, MatFormFieldModule, MatInputModule],
  templateUrl: './sign-in-page.html',
  styleUrl: './sign-in-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class SignInPage {
  private readonly auth = inject(AuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);

  protected readonly form = inject(NonNullableFormBuilder).group({
    email: ['', [Validators.required, Validators.email]],
    password: ['', Validators.required],
  });
  protected readonly pending = signal(false);
  protected readonly error = signal<string | null>(null);

  async submit(): Promise<void> {
    if (this.form.invalid || this.pending()) {
      return;
    }
    this.pending.set(true);
    this.error.set(null);
    const { email, password } = this.form.getRawValue();
    try {
      await this.auth.signIn(email, password);
      await this.router.navigateByUrl(safeReturnUrl(this.route.snapshot.queryParamMap.get('returnUrl')));
    } catch (failure) {
      this.form.controls.password.reset();
      this.error.set(signInMessage(failure));
    } finally {
      this.pending.set(false);
    }
  }
}

/** Identity errors and API 401s get one generic message, so the page never says which part was wrong. */
export function signInMessage(failure: unknown): string {
  if (!(failure instanceof HttpErrorResponse) || failure.status === 401) {
    return 'Sign-in failed. Check your email and password.';
  }
  if (failure.status === 403) {
    return 'This account cannot use the operator workspace.';
  }
  return toUiError(failure).message;
}
```

`web/src/app/core/auth/sign-in-page.html`:

```html
<h1>Sign in</h1>
<form [formGroup]="form" (ngSubmit)="submit()" novalidate>
  <mat-form-field appearance="outline">
    <mat-label>Email</mat-label>
    <input matInput type="email" formControlName="email" autocomplete="username" required />
  </mat-form-field>
  <mat-form-field appearance="outline">
    <mat-label>Password</mat-label>
    <input matInput type="password" formControlName="password" autocomplete="current-password" required />
  </mat-form-field>
  @if (error(); as message) {
    <p class="error" role="alert">{{ message }}</p>
  }
  <button mat-flat-button type="submit" [disabled]="pending()">Sign in</button>
</form>
```

`web/src/app/core/auth/sign-in-page.scss`:

```scss
:host {
  display: block;
  max-width: 24rem;
  margin: 3rem auto;
}

form {
  display: flex;
  flex-direction: column;
  gap: 0.5rem;
}

.error {
  color: var(--mat-sys-error);
}
```

Run: `npm --prefix web test`
Expected: PASS, 12 tests.

- [ ] **Step 6: Write the Firebase identity client**

`web/src/app/core/auth/firebase-identity-client.ts`:

```ts
// implements: RGW-WEB-02
import { initializeApp } from 'firebase/app';
import { type Auth, inMemoryPersistence, initializeAuth, signInWithEmailAndPassword, signOut } from 'firebase/auth';
import type { AppConfig } from '../config/app-config';
import type { IdentityClient } from './identity-client';

/**
 * Firebase Auth against the operator tenant. inMemoryPersistence keeps the session and its ID token in this page's
 * memory only, never in localStorage, sessionStorage or IndexedDB; a reload means signing in again. No
 * popupRedirectResolver is passed, so no auth iframe or third-party script is loaded.
 */
export class FirebaseIdentityClient implements IdentityClient {
  private readonly auth: Auth;

  constructor(config: AppConfig) {
    const app = initializeApp({ apiKey: config.firebaseApiKey }, 'comply-web');
    this.auth = initializeAuth(app, { persistence: inMemoryPersistence });
    this.auth.tenantId = config.operatorTenantId;
  }

  async signIn(email: string, password: string): Promise<void> {
    await signInWithEmailAndPassword(this.auth, email, password);
  }

  async idToken(forceRefresh: boolean): Promise<string | null> {
    const user = this.auth.currentUser;
    return user ? user.getIdToken(forceRefresh) : null;
  }

  signOut(): Promise<void> {
    return signOut(this.auth);
  }
}
```

The Playwright tests in Task 6 cover this class: sign-in, no storage, a reload that ends the session, and the refresh. It has no unit test, because the Firebase SDK would need a network or a large mock.

- [ ] **Step 7: Run the web checks**

Run: `npm --prefix web run lint`, `npm --prefix web test`, `npm --prefix web run build`.
Expected: all pass, with 12 unit tests. `grep -rn 'localStorage\|sessionStorage\|indexedDB\|console\.' web/src` prints only the doc comment in `firebase-identity-client.ts` (line 9) that says nothing is stored there.

- [ ] **Step 8: Commit**

```bash
git add web/src/app/core/auth
git commit -m "Sign operators in with in-memory Firebase auth, attach tokens to API calls only, and refresh once on 401"
```

---

### Task 5: The application shell, routes and the home page

**Files:**
- Modify (replace the generated content): `web/src/index.html`, `web/src/main.ts`, `web/src/styles.scss`, `web/src/app/app.config.ts`, `web/src/app/app.routes.ts`, `web/src/app/app.ts`, `web/src/app/app.html`, `web/src/app/app.scss`
- Create: `web/src/app/features/home/home-page.ts`

**Interfaces:**
- Consumes: `loadAppConfig`, `APP_CONFIG`, `AppConfig` (Task 3); `IDENTITY_CLIENT`, `FirebaseIdentityClient`, `authInterceptor`, `signedInGuard`, `SignInPage`, `AuthService` (Task 4).
- Produces:
  - `appConfig(config: AppConfig): ApplicationConfig`, `routes: Routes`, `App` (selector `app-root`), `HomePage`;
  - the `ngCspNonce="COMPLY_CSP_NONCE"` marker in `index.html`, which Task 6's nginx replaces.

- [ ] **Step 1: Write the page and the bootstrap**

`web/src/index.html`:

```html
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <title>Comply</title>
  <base href="/">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <link rel="icon" type="image/x-icon" href="favicon.ico">
</head>
<body>
  <app-root ngCspNonce="COMPLY_CSP_NONCE"></app-root>
</body>
</html>
```

`web/src/main.ts`:

```ts
import { bootstrapApplication } from '@angular/platform-browser';
import { App } from './app/app';
import { appConfig } from './app/app.config';
import { loadAppConfig } from './app/core/config/app-config';

loadAppConfig()
  .then((config) => bootstrapApplication(App, appConfig(config)))
  .catch(() => {
    document.body.textContent = 'Comply could not start. Try again later.';
  });
```

`web/src/styles.scss`:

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
```

- [ ] **Step 2: Write the application config and routes**

`web/src/app/app.config.ts`:

```ts
import { provideHttpClient, withFetch, withInterceptors } from '@angular/common/http';
import { type ApplicationConfig, provideBrowserGlobalErrorListeners } from '@angular/core';
import { provideRouter } from '@angular/router';
import { routes } from './app.routes';
import { authInterceptor } from './core/auth/auth.interceptor';
import { FirebaseIdentityClient } from './core/auth/firebase-identity-client';
import { IDENTITY_CLIENT } from './core/auth/identity-client';
import { APP_CONFIG, type AppConfig } from './core/config/app-config';

export function appConfig(config: AppConfig): ApplicationConfig {
  return {
    providers: [
      provideBrowserGlobalErrorListeners(),
      provideRouter(routes),
      provideHttpClient(withFetch(), withInterceptors([authInterceptor])),
      { provide: APP_CONFIG, useValue: config },
      { provide: IDENTITY_CLIENT, useFactory: () => new FirebaseIdentityClient(config) },
    ],
  };
}
```

`web/src/app/app.routes.ts`:

```ts
import type { Routes } from '@angular/router';
import { SignInPage } from './core/auth/sign-in-page';
import { signedInGuard } from './core/auth/signed-in.guard';
import { HomePage } from './features/home/home-page';

export const routes: Routes = [
  { path: 'sign-in', component: SignInPage, title: 'Sign in · Comply' },
  { path: '', component: HomePage, canActivate: [signedInGuard], title: 'Comply' },
  { path: '**', redirectTo: '' },
];
```

- [ ] **Step 3: Write the shell and the home page**

`web/src/app/app.ts`:

```ts
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatToolbarModule } from '@angular/material/toolbar';
import { Router, RouterOutlet } from '@angular/router';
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

  async signOut(): Promise<void> {
    await this.auth.signOut();
    await this.router.navigateByUrl('/sign-in');
  }
}
```

`web/src/app/app.html`:

```html
<a class="skip-link" href="#main">Skip to content</a>
<mat-toolbar>
  <span class="product">Comply operator workspace</span>
  <span class="spacer"></span>
  @if (auth.me(); as me) {
    <span class="who">{{ me.subjectRef }}</span>
    <button mat-button type="button" (click)="signOut()">Sign out</button>
  }
</mat-toolbar>
<main id="main" tabindex="-1">
  <router-outlet />
</main>
```

`web/src/app/app.scss`:

```scss
.spacer {
  flex: 1 1 auto;
}

.who {
  margin-right: 0.5rem;
  font-size: 0.875rem;
}

main {
  padding: 1rem 1.5rem;
}

.skip-link {
  position: absolute;
  left: -10000px;
}

.skip-link:focus {
  position: static;
}
```

`web/src/app/features/home/home-page.ts`:

```ts
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AuthService } from '../../core/auth/auth.service';

@Component({
  selector: 'app-home-page',
  template: `
    <h1>Operator workspace</h1>
    @if (auth.me(); as me) {
      <p>Signed in as {{ me.subjectRef }}.</p>
      <p>Roles: {{ me.roles.length > 0 ? me.roles.join(', ') : 'none' }}</p>
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class HomePage {
  protected readonly auth = inject(AuthService);
}
```

- [ ] **Step 4: Run the web checks**

Run: `npm --prefix web run lint`, `npm --prefix web test`, `npm --prefix web run build`.
Expected:
- all pass, with 12 unit tests;
- the build prints an initial total near 548 kB raw, with no budget warning;
- `grep -c 'ngcspnonce="COMPLY_CSP_NONCE"' web/dist/web/browser/index.html` prints `1` (the build lowercases the attribute);
- `grep -c '<script>' web/dist/web/browser/index.html` prints `0` (no inline script).

- [ ] **Step 5: Commit**

```bash
git add web/src/index.html
git add web/src/main.ts
git add web/src/styles.scss
git add web/src/app/app.config.ts
git add web/src/app/app.routes.ts
git add web/src/app/app.ts
git add web/src/app/app.html
git add web/src/app/app.scss
git add web/src/app/features/home/home-page.ts
git commit -m "Add the operator shell, guarded routes and runtime-configured bootstrap"
```

If `ng new` created files that are now unused (for example a default `app.css`), delete them with `git rm` in this commit, and list them in the report.

---

### Task 6: The nginx image with CSP and the Playwright tests

**Files:**
- Create: `web/nginx/default.conf.template`, `web/nginx/security-headers.inc.template`, `web/nginx/05-comply-config.sh`, `web/Dockerfile`, `web/.dockerignore`
- Create: `web/playwright.config.ts`, `web/e2e/fakes.ts`, `web/e2e/sign-in.spec.ts`, `web/e2e/headers.spec.ts`

**Interfaces:**
- Consumes: the Task 5 build output (`dist/web/browser`) and its `ngcspnonce` marker; the npm scripts `e2e:image` and `e2e` (Task 2).
- Produces: the image `comply-web:e2e` (local only), and the Playwright suite that Task 7's CI job runs.

- [ ] **Step 1: Write the Playwright suite (it must fail: there is no image yet)**

`web/playwright.config.ts`:

```ts
import { defineConfig, devices } from '@playwright/test';

// Runs against the built comply-web image (npm run e2e:image). The API and Google identity endpoints are mocked in
// each test with page.route; the container never needs network access.
const PORT = 8081;

export default defineConfig({
  testDir: './e2e',
  forbidOnly: !!process.env['CI'],
  retries: 0,
  workers: 1,
  reporter: process.env['CI'] ? [['list'], ['html', { open: 'never' }]] : 'list',
  use: { baseURL: `http://localhost:${PORT}`, trace: 'retain-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: {
    command:
      `docker run --rm --name comply-web-e2e -p ${PORT}:8080` +
      ' -e COMPLY_API_ORIGIN=http://localhost:9' +
      ' -e COMPLY_FIREBASE_API_KEY=fake-api-key' +
      ' -e COMPLY_OPERATOR_TENANT_ID=operators-e2e' +
      ' comply-web:e2e',
    url: `http://localhost:${PORT}/config.json`,
    reuseExistingServer: false,
    timeout: 60_000,
    gracefulShutdown: { signal: 'SIGTERM', timeout: 10_000 },
  },
});
```

`web/e2e/fakes.ts`:

```ts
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

export interface Fakes {
  readonly apiAuthorizations: string[];
  readonly refreshCount: () => number;
}

/**
 * Mocks Identity Toolkit, Secure Token and the API. meStatuses lists the status /v1/me returns per call (the last
 * one repeats); a 200 returns the operator.
 */
export async function installFakes(page: Page, meStatuses: number[] = [200]): Promise<Fakes> {
  const apiAuthorizations: string[] = [];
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
      'Access-Control-Allow-Headers': 'Authorization',
      'Access-Control-Allow-Methods': 'GET, POST',
    };
    if (request.method() === 'OPTIONS') {
      return route.fulfill({ status: 204, headers: cors });
    }
    apiAuthorizations.push(request.headers()['authorization'] ?? '');
    if (new URL(request.url()).pathname === '/v1/me') {
      const status = meStatuses[Math.min(meCalls, meStatuses.length - 1)];
      meCalls += 1;
      if (status === 200) {
        return route.fulfill({
          headers: cors,
          json: { tenantId: 'tenant-1', subjectRef: 'operator-1', roles: ['CATALOG_REVIEWER'], tenantStatus: 'ACTIVE' },
        });
      }
      return route.fulfill({
        status,
        headers: { ...cors, 'Content-Type': 'application/problem+json' },
        json: { type: 'about:blank', title: 'Refused', status },
      });
    }
    return route.fulfill({ status: 404, headers: cors, json: { type: 'about:blank', title: 'Not Found', status: 404 } });
  });

  return { apiAuthorizations, refreshCount: () => refreshes };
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

export async function signIn(page: Page): Promise<void> {
  await page.goto('/');
  await page.getByLabel('Email').fill('operator@example.test');
  await page.getByLabel('Password').fill('not-a-real-password');
  await page.getByRole('button', { name: 'Sign in' }).click();
}
```

`web/e2e/sign-in.spec.ts`:

```ts
import { expect, test } from '@playwright/test';
import { installFakes, signIn, watchCspViolations } from './fakes';

test('RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored', async ({ page }) => {
  const violations = await watchCspViolations(page);
  const fakes = await installFakes(page);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Operator workspace' })).toBeVisible();
  await expect(page.getByText('Signed in as operator-1.')).toBeVisible();
  expect(fakes.apiAuthorizations).toEqual([expect.stringMatching(/^Bearer [\w-]+\.[\w-]+\.unsigned$/)]);
  expect(violations).toEqual([]);

  const storage = await page.evaluate(async () => ({
    local: window.localStorage.length,
    session: window.sessionStorage.length,
    databases: (await indexedDB.databases()).map((database) => database.name),
  }));
  expect(storage.local).toBe(0);
  expect(storage.session).toBe(0);
  expect(storage.databases).not.toContain('firebaseLocalStorageDb');
});

test('RGWWEB02 a reload ends the session', async ({ page }) => {
  await installFakes(page);
  await signIn(page);
  await expect(page.getByRole('heading', { name: 'Operator workspace' })).toBeVisible();

  await page.reload();

  await expect(page).toHaveURL(/\/sign-in\?returnUrl=%2F$/);
});

test('RGWWEB02 a 401 refreshes the token once and retries', async ({ page }) => {
  const fakes = await installFakes(page, [401, 200]);

  await signIn(page);

  await expect(page.getByRole('heading', { name: 'Operator workspace' })).toBeVisible();
  expect(fakes.refreshCount()).toBe(1);
  expect(fakes.apiAuthorizations).toHaveLength(2);
  expect(fakes.apiAuthorizations[0]).not.toBe(fakes.apiAuthorizations[1]);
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

`web/e2e/headers.spec.ts`:

```ts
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
  for (const path of ['/missing-ABCDEFGH.js', '/missing.png', '/.env']) {
    const response = await request.get(path);
    expect(response.status(), path).toBe(404);
    expectSecurityHeaders(response);
  }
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

Run: `npx --prefix web playwright install chromium`, then `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e` (sandbox off).
Expected: FAIL. The web server cannot start because the image `comply-web:e2e` does not exist.

- [ ] **Step 2: Write the nginx configuration and the start-up check**

`web/nginx/security-headers.inc.template`:

```nginx
# implements: RGW-WEB-03
# Included in every location: nginx drops server-level add_header lines in any location that has its own.
add_header Content-Security-Policy "default-src 'self'; style-src 'self' 'nonce-$request_id'; connect-src 'self' ${COMPLY_API_ORIGIN} https://identitytoolkit.googleapis.com https://securetoken.googleapis.com; frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'" always;
add_header X-Content-Type-Options "nosniff" always;
add_header Referrer-Policy "no-referrer" always;
```

`web/nginx/default.conf.template`:

```nginx
# implements: RGW-WEB-03
# Rendered by the image's envsubst step at start; only ${COMPLY_*} names are substituted (NGINX_ENVSUBST_FILTER).
server {
    listen 8080;
    server_name _;
    server_tokens off;
    root /usr/share/nginx/html;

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

    # Build output named <name>-<8-character hash>.js|.css (outputHashing all) never changes.
    location ~ "^/[A-Za-z0-9_-]+-[A-Z0-9]{8}\.(js|css)$" {
        include /etc/nginx/conf.d/security-headers.inc;
        add_header Cache-Control "public, max-age=31536000, immutable" always;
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

`web/nginx/05-comply-config.sh`:

```sh
#!/bin/sh
# implements: RGW-WEB-03
# Runs before the image's envsubst step. The three settings are substituted into the CSP header and /config.json, so
# each must match its pattern exactly (one line, no quotes or spaces) or the container refuses to start. Values are
# never printed.
set -eu

fail() {
    echo "comply-web: $1 is missing or malformed" >&2
    exit 1
}

check() {
    name=$1
    value=$2
    pattern=$3
    [ -n "$value" ] || fail "$name"
    [ "$(printf '%s' "$value" | wc -l)" -eq 0 ] || fail "$name"
    printf '%s' "$value" | grep -Eq "$pattern" || fail "$name"
}

check COMPLY_API_ORIGIN "${COMPLY_API_ORIGIN:-}" '^(https://[a-z0-9.-]+|http://localhost)(:[0-9]{1,5})?$'
check COMPLY_FIREBASE_API_KEY "${COMPLY_FIREBASE_API_KEY:-}" '^[A-Za-z0-9_-]{1,128}$'
check COMPLY_OPERATOR_TENANT_ID "${COMPLY_OPERATOR_TENANT_ID:-}" '^[A-Za-z0-9_-]{1,128}$'
```

- [ ] **Step 3: Write the image**

`web/Dockerfile`:

```dockerfile
# implements: RGW-WEB-03
# Build stage: the same Node as .nvmrc and CI.
FROM node:26.14.0-alpine@sha256:454d0b047f8c94058fee4e5c4c05c6ff84eb61989321c334cbb6f343f295a9eb AS build
WORKDIR /web
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts
COPY . .
RUN npm run build

# Serve stage: unprivileged nginx (user 101, port 8080), static files only.
FROM nginxinc/nginx-unprivileged:1.30.6-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03
ENV NGINX_ENVSUBST_FILTER=^COMPLY_
COPY nginx/default.conf.template nginx/security-headers.inc.template /etc/nginx/templates/
COPY --chmod=0755 nginx/05-comply-config.sh /docker-entrypoint.d/05-comply-config.sh
COPY --from=build /web/dist/web/browser /usr/share/nginx/html
EXPOSE 8080
```

`web/.dockerignore`:

```
node_modules
dist
.angular
playwright-report
test-results
```

- [ ] **Step 4: Build the image and run the suite**

Run, with the sandbox off:
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`

Expected: `10 passed`.

- [ ] **Step 5: Prove the start-up check and the user**

Run, with the sandbox off:
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock docker run --rm -e COMPLY_API_ORIGIN=http://api.example.test -e COMPLY_FIREBASE_API_KEY=fake-api-key -e COMPLY_OPERATOR_TENANT_ID=operators-e2e comply-web:e2e`
  Expected: `comply-web: COMPLY_API_ORIGIN is missing or malformed` and exit code 1. An `http` origin other than localhost is refused.
- `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock docker run --rm --entrypoint id comply-web:e2e`
  Expected: `uid=101(nginx)`.

Record both outputs in the report.

- [ ] **Step 6: Commit**

```bash
git add web/nginx
git add web/Dockerfile
git add web/.dockerignore
git add web/playwright.config.ts
git add web/e2e
git commit -m "Serve comply-web from unprivileged nginx with a nonce CSP and prove sign-in and headers in Playwright"
```

---

### Task 7: The CI `web` job

**Files:**
- Modify: `.github/workflows/ci.yml` (append only, after the last line of the `images` job)
- Modify: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java` (one new test)

**Interfaces:**
- Consumes: the npm scripts (Task 2), `web/.nvmrc`, `web/package-lock.json`, and the Playwright suite (Task 6).
- Produces: the `web` job that RGW-WEB-01 points at.

- [ ] **Step 1: Write the failing workflow test**

Add to `CiWorkflowTest`:

```java
    @Test
    @Tag("RGW-WEB-01")
    void RGWWEB01_webJobChecksTypesLintsTestsBuildsAndRunsTheImageTests() throws Exception {
        String workflow = Files.readString(RepoPaths.repoRoot().resolve(CI));
        String web = job(workflow, "web");

        assertThat(web).isNotEmpty().contains(
                "# implements: RGW-WEB-01",
                "contents: read",
                "working-directory: web",
                "actions/setup-node@v4",
                "node-version-file: web/.nvmrc",
                "cache-dependency-path: web/package-lock.json");
        // Every check runs, in this order: types are current before lint, unit tests before the image.
        List<String> runs = web.lines().map(String::strip).filter(line -> line.startsWith("run: ")).toList();
        assertThat(runs).containsExactly(
                "run: npm ci",
                "run: npm run api:check",
                "run: npm run lint",
                "run: npm run lint:rules",
                "run: npm test",
                "run: npm run build",
                "run: npm run e2e:image",
                "run: npx playwright install --with-deps chromium",
                "run: npm run e2e");
        // The web job reads no secrets, gets no identity token and pushes nothing.
        assertThat(web).doesNotContain("secrets.", "id-token", "docker push", "needs:");
    }
```

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=CiWorkflowTest -Dsurefire.failIfNoSpecifiedTests=false`
Expected: FAIL in `RGWWEB01_…`, because the `web` job text is empty.

- [ ] **Step 2: Append the job**

Add these lines at the very end of `.github/workflows/ci.yml`, after the last line of the `images` job. Leave exactly one blank line between that line and `  web:`, and change nothing above:

```yaml

  web:
    # implements: RGW-WEB-01
    # The operator web app (web/): exact install, generated-type check, lint, lint-rule proof, unit tests, build, then
    # Playwright against the locally built nginx image with every network call faked. Nothing is pushed (RGW-5).
    runs-on: ubuntu-latest
    permissions:
      contents: read
    defaults:
      run:
        working-directory: web
    steps:
      - uses: actions/checkout@v4

      - name: Set up Node
        uses: actions/setup-node@v4
        with:
          node-version-file: web/.nvmrc
          cache: npm
          cache-dependency-path: web/package-lock.json

      - name: Install
        run: npm ci

      - name: Generated API types are current
        run: npm run api:check

      - name: Lint
        run: npm run lint

      - name: Lint rules reject raw HTML
        run: npm run lint:rules

      - name: Unit tests
        run: npm test

      - name: Build
        run: npm run build

      - name: Build the image
        run: npm run e2e:image

      - name: Install Chromium
        run: npx playwright install --with-deps chromium

      - name: Playwright
        run: npm run e2e

      - name: Upload the Playwright report
        if: failure()
        uses: actions/upload-artifact@v4
        with:
          name: playwright-report
          path: web/playwright-report
          if-no-files-found: ignore
```

- [ ] **Step 3: Run the workflow tests**

Run the `CiWorkflowTest` command from Step 1.
Expected: PASS, all tests, including `DECPROTO_prototypeWorkflowIsAnExactPrefixOfTheCurrentFile` and the `images` job test. The `images` job's text still ends where `  web:` begins.

Then run `git diff -U0 .github/workflows/ci.yml`. Every changed line must start with `+`, and the first hunk must start after the old last line.

- [ ] **Step 4: Run the full Java build**

Run: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-1`
Expected: BUILD SUCCESS. `RepositoryHygieneTest` now also scans the tracked `web/` text files (`.json`, `.md`, `.conf`, `.sh`). They must not trip it. In particular, `web/package-lock.json` holds `@inquirer/password` keys, which the pattern does not match. If the test does trip, stop and report: never add an allowlist entry.

- [ ] **Step 5: Commit**

```bash
git add .github/workflows/ci.yml
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/CiWorkflowTest.java
git commit -m "Add the CI web job: type check, lint, unit tests, build and Playwright against the image"
```

---

### Task 8: Evidence and the gate build

**Files:**
- Modify: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (section A.24, rows RGW-WEB-01..03)
- Modify: `platform/README.md` (the Rule Governance Workbench `Planned` row)
- Create: `docs/superpowers/evidence/RGW-2-gate.md`

**Interfaces:**
- Consumes:
  - the commits of Tasks 1–7, plus the final-review fix commit if there is one;
  - the task reports: the release-page note (Task 2), the lint-rule failure proof (Task 2), the drift proof (Task 3), and the start-up and user proofs (Task 6).
- Produces: the evidence record for PROC-08.

- [ ] **Step 1: Run every web check from a clean install**

Run, in order, from the worktree root (Docker steps with the sandbox off):
1. `npm --prefix web ci`
2. `npm --prefix web run api:check`
3. `npm --prefix web run lint`
4. `npm --prefix web run lint:rules`
5. `npm --prefix web test`
6. `npm --prefix web run build`
7. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
8. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`

Expected: all pass, with 12 unit tests, 10 Playwright tests and an initial bundle near 548 kB. Record each result line.

- [ ] **Step 2: Mark the RGW-2 rows implemented**

In section A.24, change the status of `RGW-WEB-01`, `RGW-WEB-02` and `RGW-WEB-03` from `PLANNED` to `IMPLEMENTED`. Nothing else changes.

In `platform/README.md`, replace this row:

```markdown
| Rule Governance Workbench: operator web app, review and publication journey | Planned | phase:RGW-2, phase:RGW-3, phase:RGW-4, phase:RGW-5 | - |
```

with these two rows:

```markdown
| Rule Governance Workbench web foundation: operator sign-in, generated API types, nginx image with CSP, CI web job | Implemented | phase:RGW-2 | RGW-2-gate.md |
| Rule Governance Workbench: review and publication journey, deployment | Planned | phase:RGW-3, phase:RGW-4, phase:RGW-5 | - |
```

- [ ] **Step 3: Security pass**

Spec §8 asks for a security check before each gate. Check each item and record the result (pass, or the finding) in the evidence:

- **Token handling.**
  - `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment in `firebase-identity-client.ts` that says nothing is stored there.
  - `FirebaseIdentityClient` uses `inMemoryPersistence`.
  - The Playwright test `RGWWEB02 RGWWEB03 an operator signs in with no CSP violations and nothing stored` passes.
- **Token scope.** The interceptor attaches the token only to URLs that start with `apiOrigin + '/'` (unit test `RGWWEB02 sends the token to the API origin only`).
- **Raw HTML.**
  - `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing.
  - `lint:rules` passes, and Task 2 proved that it fails when a rule is removed.
- **CSP.**
  - No `'unsafe-inline'` or `'unsafe-eval'` anywhere: `grep -rn "unsafe-" web/nginx web/src` prints only the comment in `default.conf.template` that says there is none, and the `app-config.spec.ts` input that proves such a value is refused.
  - The Playwright CSP-violation watcher saw none.
  - Each `index.html` response gets a fresh nonce (Playwright header test).
- **Configuration injection.** The start-up script refuses a malformed value (Task 6 Step 5 output).
- **Open redirect.** `safeReturnUrl` refuses `//host`, `/\host` and absolute URLs (unit test).
- **Messages.** No server `title` or `detail` text is shown (unit test `RGWWEB02 falls back to the status for unknown codes and never shows server text`). Sign-in messages are generic.
- **Dependencies (D16).** Run `npm --prefix web audit` and `npm --prefix web audit --omit=dev` (sandbox off) and record both totals. Expected after D16: only the firebase findings (Firestore and gRPC, not imported by the app) and the `@hey-api/openapi-ts` findings (dev-only generator). Any other finding: stop and report.
- **Image.** nginx runs as uid 101 on port 8080, with `server_tokens off`. Both base images are pinned by digest.
- **Secrets.** Scan the committed `web/` tree with gitleaks. A worktree's `.git` is a file, so export the tree first:
  - `mkdir -p /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw2-scan`
  - `git archive --format=tar -o /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw2-scan/web.tar HEAD web .gitleaks.toml`
  - `tar -xf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw2-scan/web.tar -C /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw2-scan`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock docker run --rm -v /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw2-scan:/repo ghcr.io/gitleaks/gitleaks:v8.28.0 dir /repo --config /repo/.gitleaks.toml --redact --exit-code 1` (sandbox off)

  Expected: `no leaks found` with the D17 allowlist entry in place. If it finds anything, stop and report it by path:line. Never add another allowlist entry.

- [ ] **Step 4: Run the gate build**

Check that no other Maven build is running, then run:
`DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-2 -Dcomply.gate=true`

This step runs after Step 5 has written the evidence file: the P rows need an evidence record that cites them. So write the evidence with this section left as "pending", run the build, then fill in the section.

Expected: BUILD SUCCESS. Every row due at RGW-2 (P0..P5a, RGW-1 and RGW-2) is IMPLEMENTED and verified. P5b and RGW-3..RGW-5 rows are pending. Record the commit, the finish time, the total time, and the summed test counts (unit and integration, across all modules).

- [ ] **Step 5: Write the evidence**

`docs/superpowers/evidence/RGW-2-gate.md`, with the same sections as `docs/superpowers/evidence/RGW-1-gate.md`:

1. **Commits:** a table of task, commit and subject.
2. **What is now verified locally:** a table of requirement, component and proof.
   - RGW-WEB-01: the CI job (`CiWorkflowTest#RGWWEB01_webJobChecksTypesLintsTestsBuildsAndRunsTheImageTests`), the `lint:rules` output and the removal proof, and `api:check` with the drift proof.
   - RGW-WEB-02: each unit test by spec file and title, and the Playwright sign-in tests by title.
   - RGW-WEB-03: the Playwright header tests by title, the unit config tests, and the start-up refusal output.
   - RGW-API-03 and RGW-API-08: the two new Java tests (`Class#method`).
3. **Versions:** the pinned list, and the Task 2 release-page note (each page, the date read, the status).
4. **Gaps closed:**
   - operators can sign in to a hardened shell;
   - the API types cannot silently drift from the contract;
   - both RGW-1 carry items are closed.
5. **Gate B decisions applied:** D1–D15, with the human's approval words.
6. **PROC-04: changed assertions:** expected "None: Tasks 1 and 7 only add tests." List any other change found in the task reports.
7. **Security pass:** the Step 3 results.
8. **Web checks:** the Step 1 result lines.
9. **Gate build:** the command, commit, result, finish time, total time and test counts.
10. **Still open:**
    - The drafts, proposal queue and workbench (RGW-3), and the publication journey, conflicts, the real-API Playwright journey and the accessibility pass (RGW-4).
    - `comply-web` Terraform, `COMPLY_WEB_ORIGINS`, the image registry and signing for `comply-web`, and the dev deploy (RGW-5, each separately approved).
    - The real Firebase API key and operator tenant ID are set only in RGW-5.
    - `/v1/me` is not in an OpenAPI document; `Me` is hand-typed (D7).
    - A reload signs the operator out (D5).
11. **PROC-08:** left as "Pending human approval."

- [ ] **Step 6: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git add platform/README.md
git add docs/superpowers/evidence/RGW-2-gate.md
git commit -m "Record the RGW-2 web foundation gate evidence"
```

Then stop for PROC-08. Silence is not approval.
