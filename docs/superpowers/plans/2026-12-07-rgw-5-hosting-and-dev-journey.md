# RGW-5 — Rule Governance Workbench hosting and the dev AI journey Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:**
- The RGW-5 hardening items close in `web/`:
  - a tab left open across a deploy says so and offers a reload (RGW-WEB-02);
  - the RGW-4 review items listed in D3 close, each with a unit test.
- Terraform defines `comply-web`: its own service account with no roles, no secrets, scale to zero, 128 MiB. It also sets the API's `COMPLY_WEB_ORIGINS` to comply-web's one origin (RGW-TF-01). The AI proposal settings are wired on dev only, off by default.
- Two read-and-copy steps join the `comply-db-bootstrap` job for the dev journey:
  - `sample-draft` makes one small HIPAA draft;
  - `ai-usage` reports one draft's calls, tokens and recorded cost.
- Three offline-tested scripts in `ops/rgw5/` check the deployed web, start the one AI run and turn the usage into the evidence's cost table.
- Then, on dev, each step only with its own human approval (RGW-OPS-01):
  - push the images;
  - apply comply-web;
  - make the sample draft;
  - check sign-in;
  - turn AI on;
  - run the AI once on that draft;
  - have two operators review, approve and publish it through the UI;
  - read the usage and cost;
  - turn AI off.
- Prod is validated only. Nothing is planned or applied there.

**Architecture:**
- `web/`:
  - `core/reload.ts`: a `RELOAD` token.
  - `App` watches `NavigationError` for the browsers' "failed to fetch a dynamically imported module" message. It then shows a `role="alert"` notice with a "Reload page" button. Its first-navigation count now includes a failed first navigation.
  - The workbench and draft pages keep their command buttons focusable while disabled (`disabledInteractive`), with a hint for a missing reason.
  - `PublicationStore` says when the draft could not be read again.
- `infra/terraform`:
  - new module `modules/cloudrun-web`: one public Cloud Run v2 service. The pages hold no data; the API checks every request.
  - `modules/iam` gains the `web` account with no roles.
  - `modules/project-services` gains `aiplatform.googleapis.com`.
  - `modules/comply-stack`:
    - derives the origin `https://comply-web-<project number>.<region>.run.app` before the service exists;
    - passes it to both the API and the web module;
    - wires the AI settings and the Vertex AI grant behind `ai_proposals_enabled`;
    - gives the bootstrap job `COMPLY_ALLOW_SAMPLE_DRAFT`.
  - `env/dev` passes the web and AI variables. `env/prod` passes only the web ones.
- `comply-api` `application.yaml`: the agent cost rates come from `COMPLY_AI_COST_INPUT_MICROS_PER_1K` and `COMPLY_AI_COST_OUTPUT_MICROS_PER_1K`, defaults unchanged.
- `ops/rgw5/`: `web_check.py`, `ai_run.py` and `cost_table.py`, standard library only, reusing `ops/p5b/common.py` and its private config file.
- Docs: `docs/runbooks/agent-proposals.md` is corrected (cost settings, thinking tokens, the IAM binding). `docs/runbooks/operations.md` gains the RGW-5 dev steps.

**Tech Stack:**
- Web: unchanged from RGW-4. Angular 22.3.2 and Angular Material 22.3.2 (now also `disabledInteractive`), Vitest through `ng test`, ESLint, Playwright 1.65.2, nginx-unprivileged 1.30.6. No dependency changes.
- Infra: Terraform with the `hashicorp/google` provider already locked in the env directories (no upgrade). PostgreSQL `psql` in the bootstrap image, unchanged.
- Java test side: JUnit 5 with AssertJ (`InfraPolicyTest`), Testcontainers PostgreSQL (`DatabaseBootstrapIT`).
- Ops: Python 3 standard library and `unittest`.

**Specs:**
- This work: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md`:
  - §1 decisions 2, 3 and 6;
  - §3 rows RGW-TF-01 and RGW-OPS-01;
  - §7 (threat model, CSP and caching, cost);
  - §8 (security and accessibility passes before each gate);
  - §9 (RGW-5 row: "No `terraform apply`, deploy or AI run happens without its own approval.");
  - §10 (production deployment out of scope);
  - §11 (the comply-web domain as an authorized domain).
  - Gate A was approved on 2026-12-05.
- Umbrella spec: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`. It governs. Register rows RGW-TF-01 (`T`) and RGW-OPS-01 (`P`) are in section A.24.
- RGW-4 carry items: `docs/superpowers/evidence/RGW-4-gate.md` §12, "Still open".
- P5b: `docs/superpowers/specs/2026-12-02-phase-5b-deployment-design.md` and `docs/runbooks/operations.md` ("First deployment"). The P5b deploy approval (2026-12-02) does not cover this plan.
- The Gate B decisions below amend the RGW spec once approved.

**Status:** Approved at Gate B (human, 2026-12-07, "Approve gate b", on 620493a), with D1–D18 as written. Task 8 steps each still need their own approval.

## Decisions for Gate B

These came out of a planning spike: a detached copy of the repository at 42a0f9d, in the session scratchpad, changed as shown below. Every code block below comes from that spike. The spike passed:
- web: `lint`, `lint:rules` and 97 unit tests in 20 files;
- Terraform: `fmt -check` and `validate` for `env/dev` and `env/prod`;
- `InfraPolicyTest`: 24 tests;
- `DatabaseBootstrapIT`: 5 tests;
- `ops/rgw5`: 9 offline tests; the `ops/p5b` tests (9) still pass.

Nothing touched the cloud: no `terraform plan`, no `gcloud`, no GCP authentication. D4, D7, D8, D9, D10, D11 and D13 add detail the approved spec does not have, or choose between options it leaves open, so they need a human answer.

1. **D1: scope.**
   - In:
     - the RGW-5 hardening items;
     - the RGW-4 review items listed in D3;
     - comply-web and `COMPLY_WEB_ORIGINS` in Terraform;
     - the dev AI wiring;
     - the two bootstrap steps;
     - the `ops/rgw5` scripts;
     - the runbooks;
     - and, each separately approved, the dev steps of Task 8.
   - Out:
     - prod (spec §10): validated only, never planned or applied;
     - image signing: images are pushed and deployed by digest, as P5b does; signing is left open;
     - any change to `.github/workflows/ci.yml` (D16);
     - the AI rule review UI beyond what RGW-1 to RGW-4 built.
   - The API's Java code, its OpenAPI contract and its migrations do not change. The API image is rebuilt only because RGW-1 to RGW-4 changed it since the P5b deploy, including migration V13 (D12).
2. **D2: a tab left open across a deploy.**
   - When a lazy page cannot load because its file is gone, `App` shows a notice: "Comply was updated since this page was opened. Reload the page to continue. You will need to sign in again.", with the button "Reload page". The browsers' messages are "Failed to fetch dynamically imported module" and "Importing a module script failed".
   - The page never reloads by itself: the operator may be mid-decision, and a reload signs them out (the session is in memory only).
   - Any other navigation failure shows no notice.
   - `RELOAD` is an injection token, so tests see the call without reloading the runner.
3. **D3: RGW-4 review items.**
   - Closed here, each with a unit test:
     - the workbench role note no longer shows before `/v1/me` answers;
     - a failed first navigation counts as the first, so focus still follows the next page;
     - Reject proposal and Reject draft… stay focusable while disabled and point to "Choose a reason before rejecting.";
     - a click on a disabled button sends nothing;
     - the workbench heading names the unit: "Review proposal for <locator>";
     - the drafts list gains `drafts-page.spec.ts` (4 tests);
     - after a command, a failed re-read adds "The draft could not be read again, so this page may be out of date. Reload the page." to the result;
     - the three `toMatchObject` cases in `draft-actions.spec.ts` become `toEqual`;
     - the dialog's role, autoFocus, restoreFocus and `ariaDescribedBy` are asserted as `draft-page.ts` passes them, which also closes the "I1 helper" item;
     - the reject Cancel path is tested;
     - Validate, Approve and Publish keep focus while busy (`disabledInteractive`);
     - `web/.gitignore` ignores `/coverage` and `/out-tsc` again.
   - Left open, carried to the evidence as is:
     - a publisher-only operator on `HUMAN_APPROVED` gets no reject note (RGW-4 D2 mandates it);
     - journey server diagnostics;
     - unchecked journey `command()` results;
     - the preflight RED proof;
     - the PostgreSQL port exposure and the test-jar placement;
     - the review-journey flake;
     - every older carried item.
4. **D4: the comply-web service** (needs an answer).
   - `modules/cloudrun-web`:
     - service `comply-web` as `comply-web@<project>`;
     - ingress all, invoker IAM check off (public), concurrency 80;
     - 0 to 2 instances, 1 CPU, CPU only during requests, 128 MiB;
     - port 8080, TCP startup probe;
     - the image by digest only;
     - three plain environment values and no secret.
   - The service account has no project role. Cloud Run collects its stdout logs without one.
   - It is public because sign-in happens in the page. The pages and `/config.json` hold no data: the browser API key and the tenant ID are public by design, and every API call still needs an operator token. IAP was considered and left out: it would sign operators in twice and does not fit the in-memory Identity Platform session.
   - The deploy identity may act as the `web` account, as for the other runtimes.
5. **D5: one origin, known before the service exists.**
   - `comply-stack` reads the project number and sets `web_origin = https://comply-web-<number>.<region>.run.app`, Cloud Run's deterministic URL.
   - The API's `COMPLY_WEB_ORIGINS` and the web module both take it, so one apply creates both, with no cycle and no second apply.
   - A postcondition fails the apply if the service's `urls` do not include it. The module's `uri` output is that URL, not the service's hashed `uri`, which CORS would refuse.
   - `COMPLY_API_ORIGIN` is `module.api.uri`, the API URL the P5b scripts already use.
6. **D6: the web settings.**
   - `operator_idp_tenant_id` goes in the dev variables file.
   - `firebase_api_key` is `sensitive` and comes only from `TF_VAR_firebase_api_key`, exported from the P5b config's `webApiKey` without printing it. It is public in every page, but it stays out of committed and scratch files, like every key.
   - Both are checked by pattern (`^[A-Za-z0-9_-]{1,128}$`).
   - Prod passes the same three web variables; prod is not applied.
7. **D7: the AI settings on dev** (needs an answer).
   - `comply-stack` gains:
     - `ai_proposals_enabled` (default false);
     - `ai_model_id` (default "");
     - `ai_cost_input_micros_per_1k` (300) and `ai_cost_output_micros_per_1k` (2500);
     - `allow_sample_draft` (default false).
   - The API gets `COMPLY_AI_PROPOSALS_ENABLED`, `COMPLY_AI_VERTEX_PROJECT` (the project), `COMPLY_AI_VERTEX_LOCATION` (the region), `COMPLY_AI_VERTEX_MODEL_ID` and the two cost rates.
   - The API's account holds `roles/aiplatform.user` only while the flag is on. Terraform refuses the flag without a model ID.
   - `aiplatform.googleapis.com` is enabled always. Enabling it costs nothing, and turning it off later would need a project-wide change.
   - Only dev passes the AI variables. `env/dev` sets `allow_sample_draft = true`. Prod keeps every default, so prod has no AI and no sample step.
8. **D8: three applies, each its own approval** (needs an answer).
   - **Apply 1:** comply-web, `COMPLY_WEB_ORIGINS`, the new API image, the bootstrap step flag. AI stays off.
   - **Apply 2:** AI on, with the human's model and rates.
   - **Apply 3:** AI off, model cleared, grant removed.
   - Between Apply 2 and Apply 3 come the one run and the whole UI journey. Turning AI off answers `404 FEATURE_DISABLED` to every AI endpoint, including accept and reject (agent-proposals runbook, "Turning it off"), so the review must finish first.
   - Each plan is read and its changes listed before its apply. Anything outside the expected list stops the step.
9. **D9: the sample draft** (needs an answer).
   - The dev database holds full HIPAA drafts. Each is far over `RunBudget.DEFAULT` (25 units, 80 calls, 120 s), so a run on one would stop on budget.
   - `sample-draft <locator>` therefore copies one HIPAA unit and its descendants from the latest `SUCCEEDED` `ecfr-title45-hipaa` run into:
     - a new `SUCCEEDED` run, request key `rgw5-sample`, with a synthetic content hash and no raw artifact of its own;
     - a `DRAFT_PARSED` draft.
   - It needs 1 to 4 `REQUIREMENT` or `APPLICABILITY` units, so the run is at most 17 calls. It refuses a second sample, and it runs only where `COMPLY_ALLOW_SAMPLE_DRAFT=true`.
   - It is permanent. Once published, dev's current HIPAA ruleset is this sample's accepted rules until a full HIPAA draft is published again. Dev scans use it. This is dev only.
   - The `drafts` step now also lists `DRAFT_AI_PROPOSED` drafts.
10. **D10: who does what on dev** (needs an answer).
    - Claude runs, after each approval:
      - the image pushes, the plans and applies;
      - the bootstrap steps;
      - `web_check.py` and `ai_run.py`;
      - `cost_table.py`.
    - The human, in a browser at `web_uri`:
      - signs in as `operator-reviewer`, reads the source of each proposal, accepts or rejects every one, then validates and approves the draft;
      - signs in as `operator-publisher` and publishes it.
    - Claude does not type operator passwords. The UI never starts a run (spec §1 decision 6): `ai_run.py` does, as `operator-reviewer`, once, and never retries.
    - The human also makes the two Identity Platform changes (D13) in the console.
    - The evidence records what each screen showed, in the human's words, and the server's state read back after each step.
11. **D11: the model and its rates are the human's choice** (needs an answer at Apply 2).
    - `gemini-2.5-flash` (the model the agent was built against) was retired on Vertex AI on 2026-10-20. Sources:
      - https://docs.cloud.google.com/gemini-enterprise-agent-platform/models/model-versions
      - https://modelcanary.com/event/985
      - https://manifest.build/models/vertex-ai/gemini-2.5-flash/
      - https://www.developersdigest.tech/blog/vertex-ai-shutdowns-october-2026
    - Apply 2 needs a model ID served in `us-central1`, and its list prices per 1,000 input and output tokens in micro-dollars. The plan does not pick them.
    - The cost rates feed the run's cost budget (two dollars per run), so they should be the model's real prices.
12. **D12: images and the database.**
    - Built at the commit under test and pushed to the P5b registry `us-central1-docker.pkg.dev/<project>/comply`:
      - `comply-api` (Spring Boot build-image, as P5b);
      - `comply-web` (`docker build --platform=linux/amd64`).
    - Both are deployed by digest.
    - The scan worker and ingestion keep their P5b digests. Neither changed since then, and both run with Flyway off.
    - The new API revision applies migration V13 (`rule_proposal_by_draft_locator`, one index) at startup; its rollback is `R13`.
13. **D13: sign-in from comply-web** (needs an answer).
    - Spec §11 asks for the comply-web host as an authorized domain on the operator tenant. The web uses `signInWithEmailAndPassword`, which may not check authorized domains, but the step is done anyway, as the spec says.
    - The P5b runbook restricts the browser API key to the Identity Toolkit API. The web SDK refreshes the ID token through `securetoken.googleapis.com` (Token Service API), so the key also needs that API.
    - Both changes are the human's, in the console (D10), before `web_check.py`.
    - If sign-in needs reCAPTCHA (a CSP violation for `www.google.com` or `www.gstatic.com`), stop. Changing the CSP is a new decision.
14. **D14: what proves the token path.** The RGW-4 journey mocked Identity Platform (D7 there). Here, the operators' sign-in on dev proves it end to end: comply-web's sign-in, the API's token check and `/v1/me` roles.
15. **D15: usage and cost.**
    - `ai-usage <draftId>` prints the draft, its runs, per model and stage the calls, input tokens, output tokens, recorded cost and slowest call, the totals, and the proposals by status. It runs as the migrator, read only.
    - Output tokens include thinking tokens: the agent records `billableOutputTokens()` (DEC-THINKING-TOKENS).
    - `cost_table.py` turns those lines into the evidence's Markdown table. The evidence puts the billing report's Vertex AI cost for the day beside it, and comply-web's cost assumptions (spec §7) after it.
    - The scan worker's explanation rates are unchanged.
16. **D16: CI.** The `web-journey` job's missing `timeout-minutes`, curl `--max-time` and early exit stay open. `ci.yml` is append-only and these would edit the existing job, so this is for a human.
17. **D17: PROC-04.** Nine assertions change, all in Task 2:
    - `workbench-page.spec.ts`: `expect(button('Reject proposal')?.disabled).toBe(true|false)` becomes `expect(rejectDisabled()).toBe(true|false)`, twice in "RGWUX03 offers reject without a preselected reason and enables it once one is chosen" and twice in "RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading".
    - `draft-page.spec.ts`, in "RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus":
      - `expect(button('Reject draft…')?.disabled).toBe(true)` becomes `expect(disabled('Reject draft…')).toBe(true)`;
      - `expect(button('Validate draft')?.disabled).toBe(true)` becomes `expect(disabled('Validate draft')).toBe(true)`.
    - Why: the buttons move from native `disabled` to `aria-disabled` (D3). The new helpers assert both that the button is not natively disabled and that `aria-disabled` is `true` or `false`. New assertions check that a click while disabled sends nothing. Each is as strict as before or stricter.
    - `draft-actions.spec.ts`: three `toMatchObject` become `toEqual` with the full object, in "RGWUX04 offers a reviewer validate, approve and reject only in the states that allow them" (two) and "RGWUX04 offers nothing on a closed draft or without a session" (one). This tightens them.
18. **D18: commits.** One local commit per task on `worktree-comply-crawler-normalizer-scan`, plus the evidence commits in Tasks 7 to 9. Nothing is pushed.

## Global Constraints

### Code rules

- **Requirement IDs in Java tests.** New test methods start with the ID without hyphens and carry one `@Tag` per ID: `RGWTF01_…` with `@Tag("RGW-TF-01")`, `RGWOPS01_…` with `@Tag("RGW-OPS-01")`.
- **Requirement IDs in web tests.** Each spec title starts with the ID(s) without hyphens (`RGWWEB02 …`, `RGWUX05 …`).
- **Implements markers.**
  - New or changed web source files that implement a row carry a first-line `// implements: …` comment, as the code blocks show.
  - Terraform files carry `# implements: …` on their first line. `modules/comply-stack/main.tf` gains `RGW-TF-01, RGW-OPS-01`, `env/dev/main.tf` and `env/prod/main.tf` gain `RGW-TF-01`, and `modules/cloudrun-web/main.tf` carries `RGW-TF-01`.
  - `db-bootstrap.sh` gains `RGW-OPS-01`. The `ops/rgw5` scripts carry `# implements: … (RGW-5 tooling)`.
- **Angular style:** as RGW-4 (standalone, OnPush, signals, `inject()`, interpolation only, no `console`, no `innerHTML`, no `bypassSecurityTrust*`). No dependency changes: `package.json` and `package-lock.json` do not change.
- **Terraform style:** `terraform fmt` clean. Every new variable has a type, a description and, where it takes outside input, a validation. No provider or lock-file change.
- **Python:** standard library only, run with `python3 -I`. No script prints or records a password, token or key.

### Architecture rules

- Only `ComplyApi` builds API URLs. Only `FirebaseIdentityClient` imports `firebase/*`. No token or `Me` value is stored anywhere but memory.
- The browser has no state machine of its own; the server decides every command.
- comply-web serves static files and `/config.json` only. It calls nothing in Google Cloud and holds no secret.
- The API's only allowed CORS origin is comply-web's deterministic URL.
- AI settings exist on dev only, and the Vertex AI grant exists only while the flag is on.
- The bootstrap steps never print a password, and `sample-draft` refuses to run without `COMPLY_ALLOW_SAMPLE_DRAFT=true`.

### Safety

- **Network.** Tasks 1 to 7 use no network beyond the npm and Maven caches, Docker and 127.0.0.1. No live-authority crawling, and sources are never downloaded again. Task 8 alone talks to Google Cloud, one approved step at a time.
- **Cloud.**
  - Until Task 8: no `terraform plan` or `apply`, no `gcloud`, no GCP authentication, no image push, no deploy.
  - In Task 8: each numbered step starts only after the human approves that step in this session. Silence is not approval. Approval of one step does not cover the next.
  - `terraform validate` runs only in a scratch copy with `-backend=false` and the existing provider cache. Never in `infra/terraform/env/*` itself, whose `.terraform.lock.hcl` files hold the user's uncommitted changes.
  - Never plan or apply `env/prod`.
- **The AI run.** Exactly one `ai_run.py` call, after Apply 2 and its own approval. A failed or budget-stopped run is reported, never retried without a new approval.
- **Credentials.**
  - Never print or use credential values; refer to them by path:line, SHA-256 prefix and length.
  - The P5b config (mode 0600, in the scratchpad) is read only by the scripts. `TF_VAR_firebase_api_key` is exported from it in the same command that runs Terraform, never echoed.
  - Claude never types an operator password.
  - New gitleaks allowlist entries need a human decision.
- **The Render prototype** (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is not touched.
- **`.github/workflows/ci.yml` is not changed** (D16).
- **Git.**
  - Make local commits on `worktree-comply-crawler-normalizer-scan`.
  - Stage files by explicit path. Never stage:
    - `infra/terraform/env/*/.terraform.lock.hcl`, `*.tfplan` or any tfvars file;
    - `.claude/settings.json`, `.superpowers/`;
    - `ops/p5b/__pycache__/`, `ops/rgw5/__pycache__/`;
    - `web/.vscode/`, `web/node_modules/`, `web/dist/`, `web/.angular/`, or the Playwright report and results folders.
  - Never push. No `Co-Authored-By`, "Generated with" or other attribution lines. No destructive git, no bare `git stash`, no squash, rebase or amend.
  - Run each git command on its own.
- **Never weaken a test (PROC-04).** The only changed assertions are the D17 list, made in Task 2. Report any other change to an existing test, and list it in the evidence.
- **Shell.** Never `cd` in a command. Run npm with `npm --prefix web …` from the worktree root. Use literal paths, never shell variables, inside paths. Quote globs in zsh.
- **Code blocks.**
  - New files are shown in full; changed files as a `git apply`-able diff against 42a0f9d. Both are exactly as verified in the spike.
  - Save a diff block to `/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-task<N>-<k>.diff` and run `git apply --check` then `git apply` on it. Copy full files verbatim.

### Build commands

Run from the worktree root. Check `pgrep -fl java | grep plexus-classworlds` first, and never run two Maven builds at once.

- Java normal (Task 7): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-4`
- Java gate (Task 9 only): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-5 -Dcomply.gate=true`
- Narrow Java test: `./platform/mvnw -B -f platform/pom.xml -pl comply-traceability-check -am test -Dtest=InfraPolicyTest -Dsurefire.failIfNoSpecifiedTests=false`
- Narrow integration test (Docker): `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml -pl comply-adapters -am verify -Dit.test=DatabaseBootstrapIT -DskipTests=false -Dtest=none -Dsurefire.failIfNoSpecifiedTests=false -Dfailsafe.failIfNoSpecifiedTests=false`
- Web: `npm --prefix web ci`, `npm --prefix web run api:check`, `npm --prefix web run lint`, `npm --prefix web run lint:rules`, `npm --prefix web test`, `npm --prefix web run build`, and with `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock`: `npm --prefix web run e2e:image`, `npm --prefix web run e2e`.
- Terraform, offline, in a scratch copy:
  1. `rm -rf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf`
  2. `mkdir -p /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf`
  3. `cp -R infra/terraform/modules /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/modules`
  4. `mkdir -p /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/env/dev /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/env/prod`
  5. `cp infra/terraform/env/dev/main.tf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/env/dev/main.tf`
  6. `cp infra/terraform/env/prod/main.tf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/env/prod/main.tf`
  7. For each of `dev` and `prod`: `terraform -chdir=/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/env/dev init -backend=false -input=false -plugin-dir=/Users/mickeyjoelhess/projects/comply-api-blueprint/.claude/worktrees/comply-crawler-normalizer-scan/infra/terraform/env/dev/.terraform/providers`, then `terraform -chdir=/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-tf/env/dev validate -no-color` (and the same with `prod`).
  8. `terraform fmt -recursive -check infra/terraform` (reads only; prints nothing when clean).
- Ops: `python3 -I -B -m unittest discover -s ops/rgw5 -p 'test_*.py'` and `python3 -I -B -m unittest discover -s ops/p5b -p 'test_*.py'`.
- npm, Docker and Testcontainers need the sandbox off (`dangerouslyDisableSandbox: true`) in this harness.

### Fixed values

- Notice: "Comply was updated since this page was opened. Reload the page to continue. You will need to sign in again." with the button "Reload page".
- Hint: "Choose a reason before rejecting." (`id="reject-hint"` on the workbench, `id="draft-reject-hint"` on the draft page).
- Re-read note: "The draft could not be read again, so this page may be out of date. Reload the page."
- Workbench heading: "Review proposal for <unit locator>".
- Dev: project from the P5b config, region `us-central1`, registry `us-central1-docker.pkg.dev/<project>/comply`.
  - Services `comply-api` and `comply-web`; job `comply-db-bootstrap`.
  - Origin `https://comply-web-<project number>.us-central1.run.app`.
- Bootstrap steps:
  - `sample-draft <locator>`: locator pattern `ecfr:45/164/[A-Za-z0-9.()/-]{1,200}`, request key `rgw5-sample`, 1 to 4 routed units. Exit codes: 3 when not allowed, 2 for a bad argument.
  - `ai-usage <draftId>`: line kinds `draft|`, `run|`, `usage|`, `total|`, `proposals|`.
- Operators (P5b config): `operator-reviewer` (`CATALOG_REVIEWER`) and `operator-publisher` (`CATALOG_PUBLISHER`).
- AI run: `POST /v1/admin/catalog-drafts/<draftId>/ai-proposals`, no body, client timeout 300 s, pass when `200`, `STAGED` and at least one proposal.

---

### Task 1: The shell's reload notice and first-navigation count

**Files:**
- Create: `web/src/app/core/reload.ts`
- Modify: `web/src/app/app.ts`, `web/src/app/app.html`
- Test: `web/src/app/app.spec.ts`

**Interfaces:**
- Consumes: `AuthService` (unchanged), Angular `Router` events.
- Produces: `RELOAD: InjectionToken<() => void>` in `core/reload.ts`; `App.updated: Signal<boolean>`.

- [ ] **Step 1: Write the failing tests**

Apply to `web/src/app/app.spec.ts`:

```diff
diff --git a/web/src/app/app.spec.ts b/web/src/app/app.spec.ts
--- a/web/src/app/app.spec.ts
+++ b/web/src/app/app.spec.ts
@@ -1,8 +1,9 @@
 import { Component, signal } from '@angular/core';
 import { type ComponentFixture, TestBed } from '@angular/core/testing';
-import { Router, provideRouter } from '@angular/router';
+import { Router, type Routes, provideRouter } from '@angular/router';
 import { App } from './app';
 import { AuthService } from './core/auth/auth.service';
+import { RELOAD } from './core/reload';
 
 @Component({ template: '<button type="button">Stays</button>' })
 class Page {}
@@ -50,4 +51,69 @@
     await fixture.whenStable();
     expect(document.activeElement).toBe(button);
   });
+
+  /** A fresh app whose router knows the given routes; the first navigation is left to the test. */
+  function restart(routes: Routes, reload: () => void = () => undefined): void {
+    (fixture.nativeElement as HTMLElement).remove();
+    TestBed.resetTestingModule();
+    TestBed.configureTestingModule({
+      providers: [
+        provideRouter(routes),
+        { provide: AuthService, useValue: { me: signal(null) } },
+        { provide: RELOAD, useValue: reload },
+      ],
+    });
+    router = TestBed.inject(Router);
+    fixture = TestBed.createComponent(App);
+    document.body.appendChild(fixture.nativeElement);
+  }
+
+  const alert = () => (fixture.nativeElement as HTMLElement).querySelector<HTMLElement>('[role="alert"]');
+
+  it('RGWWEB02 asks for a reload when a page cannot load because Comply was deployed again', async () => {
+    const reload = vi.fn();
+    restart(
+      [
+        { path: 'one', component: Page },
+        {
+          path: 'gone',
+          loadComponent: () =>
+            Promise.reject(new TypeError('Failed to fetch dynamically imported module: https://web.test/chunk-A1.js')),
+        },
+      ],
+      reload,
+    );
+    await router.navigateByUrl('/one');
+    await router.navigateByUrl('/gone').catch(() => undefined);
+    await fixture.whenStable();
+    expect(alert()?.textContent).toContain(
+      'Comply was updated since this page was opened. Reload the page to continue. You will need to sign in again.',
+    );
+    expect(reload).not.toHaveBeenCalled();
+    alert()?.querySelector('button')?.click();
+    expect(reload).toHaveBeenCalledTimes(1);
+  });
+
+  it('RGWWEB02 shows no reload notice when a page fails for another reason', async () => {
+    restart([
+      { path: 'one', component: Page },
+      { path: 'broken', loadComponent: () => Promise.reject(new Error('network down')) },
+    ]);
+    await router.navigateByUrl('/one');
+    await router.navigateByUrl('/broken').catch(() => undefined);
+    await fixture.whenStable();
+    expect(alert()).toBeNull();
+  });
+
+  it('RGWUX05 counts a failed first navigation as the first, so focus still follows the next page', async () => {
+    restart([
+      { path: 'one', component: Page },
+      { path: 'broken', loadComponent: () => Promise.reject(new Error('network down')) },
+    ]);
+    await router.navigateByUrl('/broken').catch(() => undefined);
+    (document.activeElement as HTMLElement | null)?.blur();
+    await router.navigateByUrl('/one');
+    await fixture.whenStable();
+    expect(document.activeElement).toBe(main());
+  });
 });
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. `./core/reload` cannot be resolved, so `app.spec.ts` does not compile.

- [ ] **Step 3: Add the token and the notice**

Create `web/src/app/core/reload.ts`:

```typescript
// implements: RGW-WEB-02
import { DOCUMENT } from '@angular/common';
import { InjectionToken, inject } from '@angular/core';

/** Reloads the page. A token so tests can see the call without reloading the test runner. */
export const RELOAD = new InjectionToken<() => void>('RELOAD', {
  providedIn: 'root',
  factory: () => {
    const doc = inject(DOCUMENT);
    return () => doc.location.reload();
  },
});
```

Apply to `web/src/app/app.ts`:

```diff
diff --git a/web/src/app/app.ts b/web/src/app/app.ts
--- a/web/src/app/app.ts
+++ b/web/src/app/app.ts
@@ -1,11 +1,15 @@
 // implements: RGW-WEB-02, RGW-UX-05
-import { ChangeDetectionStrategy, Component, Injector, afterNextRender, inject } from '@angular/core';
+import { ChangeDetectionStrategy, Component, Injector, afterNextRender, inject, signal } from '@angular/core';
 import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
 import { MatButtonModule } from '@angular/material/button';
 import { MatToolbarModule } from '@angular/material/toolbar';
-import { NavigationEnd, Router, RouterOutlet } from '@angular/router';
+import { NavigationEnd, NavigationError, Router, RouterOutlet } from '@angular/router';
 import { filter, skip } from 'rxjs';
 import { AuthService } from './core/auth/auth.service';
+import { RELOAD } from './core/reload';
+
+/** What browsers say when a lazy file named by the old index.html is gone after a deploy. */
+const STALE_CHUNK = /dynamically imported module|Importing a module script failed/i;
 
 @Component({
   selector: 'app-root',
@@ -18,14 +22,30 @@
   protected readonly auth = inject(AuthService);
   private readonly router = inject(Router);
   private readonly injector = inject(Injector);
+  private readonly reloadPage = inject(RELOAD);
+  /** True once a page could not load because Comply was deployed again since this tab opened. */
+  protected readonly updated = signal(false);
 
   constructor() {
+    this.router.events
+      .pipe(
+        filter((event) => event instanceof NavigationError),
+        takeUntilDestroyed(),
+      )
+      .subscribe((event) => {
+        const error: unknown = event.error;
+        if (STALE_CHUNK.test(error instanceof Error ? error.message : String(error))) {
+          this.updated.set(true);
+        }
+      });
     // A link that leaves the page takes focus with it, and the keyboard would start again from the top. After each
     // navigation but the first, main takes focus if nothing else holds it; a page that focuses its own heading wins.
+    // The first navigation counts whether it ends or fails, so a failed first page does not shift the count.
     this.router.events
       .pipe(
+        filter((event) => event instanceof NavigationEnd || event instanceof NavigationError),
+        skip(1),
         filter((event) => event instanceof NavigationEnd),
-        skip(1),
         takeUntilDestroyed(),
       )
       .subscribe(() =>
@@ -46,6 +66,10 @@
     document.getElementById('main')?.focus();
   }
 
+  protected reload(): void {
+    this.reloadPage();
+  }
+
   async signOut(): Promise<void> {
     await this.auth.signOut();
     await this.router.navigateByUrl('/sign-in');
```

Apply to `web/src/app/app.html`:

```diff
diff --git a/web/src/app/app.html b/web/src/app/app.html
--- a/web/src/app/app.html
+++ b/web/src/app/app.html
@@ -7,6 +7,12 @@
     <button mat-button type="button" (click)="signOut()">Sign out</button>
   }
 </mat-toolbar>
+@if (updated()) {
+  <div class="updated" role="alert">
+    <p>Comply was updated since this page was opened. Reload the page to continue. You will need to sign in again.</p>
+    <button mat-flat-button type="button" (click)="reload()">Reload page</button>
+  </div>
+}
 <main id="main" tabindex="-1">
   <router-outlet />
 </main>
```

- [ ] **Step 4: Run the tests and lint**

Run: `npm --prefix web test`, `npm --prefix web run lint`, `npm --prefix web run lint:rules`
Expected: PASS. The three new `app.spec.ts` tests pass.

- [ ] **Step 5: Commit**

```bash
git add web/src/app/core/reload.ts
git add web/src/app/app.ts
git add web/src/app/app.html
git add web/src/app/app.spec.ts
git commit -m "Offer a reload when a page cannot load after a deploy, and count a failed first navigation"
```

### Task 2: The RGW-4 review items on the workbench, draft and drafts pages

**Files:**
- Modify:
  - `web/src/app/features/proposals/workbench-page.ts`, `workbench-page.html`;
  - `web/src/app/features/drafts/draft-page.ts`, `draft-page.html`;
  - `web/src/app/features/drafts/publication-store.ts`;
  - `web/.gitignore`.
- Test:
  - `web/src/app/features/proposals/workbench-page.spec.ts`;
  - `web/src/app/features/drafts/draft-page.spec.ts`, `publication-store.spec.ts` and `draft-actions.spec.ts`;
  - new `web/src/app/features/drafts/drafts-page.spec.ts`.

**Interfaces:**
- Consumes: `CONFIRM_CONSEQUENCE_ID` from `shared/ui/confirm-dialog` (RGW-4); `DraftsPage` (RGW-3); `draftActions` (RGW-4).
- Produces: `NOT_REREAD: string` exported from `publication-store.ts`; `WorkbenchPage.roleNote: Signal<boolean>`.

- [ ] **Step 1: Write the failing tests**

Apply each of these diffs, then create the new spec file. The diffs to `workbench-page.spec.ts`, `draft-page.spec.ts` and `draft-actions.spec.ts` hold the D17 assertion changes, and only those.

```diff
diff --git a/web/src/app/features/proposals/workbench-page.spec.ts b/web/src/app/features/proposals/workbench-page.spec.ts
--- a/web/src/app/features/proposals/workbench-page.spec.ts
+++ b/web/src/app/features/proposals/workbench-page.spec.ts
@@ -118,6 +118,13 @@
     return accept?.getAttribute('aria-disabled') === 'true';
   }
 
+  /** Reject is disabled the same way, so "Choose a reason before rejecting." is announced (RGW-UX-05). */
+  function rejectDisabled(): boolean {
+    const reject = button('Reject proposal');
+    expect(reject?.disabled).toBe(false);
+    return reject?.getAttribute('aria-disabled') === 'true';
+  }
+
   it('RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint', async () => {
     await render('AI_PROPOSED');
     expect(acceptDisabled()).toBe(true);
@@ -151,11 +158,24 @@
     await render('AI_PROPOSED');
     const element: HTMLElement = fixture.nativeElement;
     expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
-    expect(button('Reject proposal')?.disabled).toBe(true);
+    expect(rejectDisabled()).toBe(true);
+    expect(text()).toContain('Choose a reason before rejecting.');
+    expect(button('Reject proposal')?.getAttribute('aria-describedby')).toBe('reject-hint');
+    button('Reject proposal')?.click();
+    await fixture.whenStable();
+    backend.expectNone(`${DRAFT}/ai-proposals/p-1/reject`);
 
     element.querySelector<HTMLInputElement>('input[type="radio"][value="LOGIC_ERROR"]')?.click();
     await fixture.whenStable();
-    expect(button('Reject proposal')?.disabled).toBe(false);
+    expect(rejectDisabled()).toBe(false);
+    expect(text()).not.toContain('Choose a reason before rejecting.');
+    expect(button('Reject proposal')?.hasAttribute('aria-describedby')).toBe(false);
+  });
+
+  it('RGWUX03 RGWUX05 names the proposal\'s unit in the page heading once it is loaded', async () => {
+    await render('AI_PROPOSED');
+    const heading = (fixture.nativeElement as HTMLElement).querySelector('h1');
+    expect(heading?.textContent?.replace(/\s+/g, ' ').trim()).toBe('Review proposal for ecfr:45/164/C/164.308(a)(1)(i)');
   });
 
   it('RGWUX03 offers only reject when the verifier failed, under a banner', async () => {
@@ -214,6 +234,13 @@
     expect(text()).not.toContain('need the catalog reviewer role');
   });
 
+  it('RGWUX04 shows no role note before the session answers', async () => {
+    me.set(null);
+    await render('AI_PROPOSED');
+    expect(text()).toContain('No decision can be made here');
+    expect(text()).not.toContain('need the catalog reviewer role');
+  });
+
   it('RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading', async () => {
     await render('AI_PROPOSED');
     const element: HTMLElement = fixture.nativeElement;
@@ -221,7 +248,7 @@
     element.querySelector<HTMLInputElement>('input[type="radio"][value="LOGIC_ERROR"]')?.click();
     await fixture.whenStable();
     expect(acceptDisabled()).toBe(false);
-    expect(button('Reject proposal')?.disabled).toBe(false);
+    expect(rejectDisabled()).toBe(false);
 
     fixture.componentRef.setInput('proposalId', 'p-2');
     await fixture.whenStable();
@@ -233,7 +260,7 @@
     expect(acceptDisabled()).toBe(true);
     expect(button('Show source text')?.getAttribute('aria-expanded')).toBe('false');
     expect(element.querySelectorAll('input[type="radio"]:checked')).toHaveLength(0);
-    expect(button('Reject proposal')?.disabled).toBe(true);
+    expect(rejectDisabled()).toBe(true);
     expect(document.activeElement).toBe(element.querySelector('h1'));
   });
 
```

```diff
diff --git a/web/src/app/features/drafts/draft-page.spec.ts b/web/src/app/features/drafts/draft-page.spec.ts
--- a/web/src/app/features/drafts/draft-page.spec.ts
+++ b/web/src/app/features/drafts/draft-page.spec.ts
@@ -2,14 +2,14 @@
 import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
 import { signal } from '@angular/core';
 import { type ComponentFixture, TestBed } from '@angular/core/testing';
-import { MatDialog } from '@angular/material/dialog';
+import { MatDialog, type MatDialogConfig } from '@angular/material/dialog';
 import { provideRouter } from '@angular/router';
 import { of } from 'rxjs';
 import type { Decision, DraftDetail, DraftSummary, ReviewResponse } from '../../core/api/generated';
 import type { Me } from '../../core/api/me';
 import { AuthService } from '../../core/auth/auth.service';
 import { APP_CONFIG } from '../../core/config/app-config';
-import type { ConfirmData } from '../../shared/ui/confirm-dialog';
+import { CONFIRM_CONSEQUENCE_ID, type ConfirmData } from '../../shared/ui/confirm-dialog';
 import { DraftPage } from './draft-page';
 
 const API = 'https://api.example.test';
@@ -63,10 +63,13 @@
   const me = signal<Me | null>(operator('reviewer-1', 'CATALOG_REVIEWER'));
   /** What the confirmation dialog was asked to say, and what the operator answers. */
   let asked: ConfirmData[];
+  /** The whole configuration each dialog was opened with. */
+  let opened: MatDialogConfig<ConfirmData>[];
   let confirmAnswer: boolean;
 
   async function render(first: DraftDetail): Promise<void> {
     asked = [];
+    opened = [];
     TestBed.configureTestingModule({
       providers: [
         provideHttpClient(),
@@ -76,8 +79,9 @@
         {
           provide: MatDialog,
           useValue: {
-            open: (_component: unknown, config: { data: ConfirmData }) => {
+            open: (_component: unknown, config: MatDialogConfig<ConfirmData> & { data: ConfirmData }) => {
               asked.push(config.data);
+              opened.push(config);
               return { afterClosed: () => of(confirmAnswer) };
             },
           },
@@ -99,6 +103,13 @@
     return [...element.querySelectorAll('button')].find((b) => b.textContent?.trim() === name);
   }
 
+  /** Disabled with aria-disabled and still in the tab order, so focus and hints are not lost (RGW-UX-05). */
+  function disabled(name: string): boolean {
+    const found = button(name);
+    expect(found?.disabled).toBe(false);
+    return found?.getAttribute('aria-disabled') === 'true';
+  }
+
   function text(): string {
     return (fixture.nativeElement as HTMLElement).textContent ?? '';
   }
@@ -122,11 +133,11 @@
     expect(button('Validate draft')).toBeDefined();
     expect(button('Approve draft')).toBeUndefined();
     expect(button('Publish draft…')).toBeUndefined();
-    expect(button('Reject draft…')?.disabled).toBe(true);
+    expect(disabled('Reject draft…')).toBe(true);
 
     button('Validate draft')?.click();
     await fixture.whenStable();
-    expect(button('Validate draft')?.disabled).toBe(true);
+    expect(disabled('Validate draft')).toBe(true);
     await answerWith('validate', answer('VALIDATED'), detail('VALIDATED'));
 
     expect(text()).toContain('Draft validated.');
@@ -212,4 +223,78 @@
     expect(text()).toContain('This item changed since you opened it. It is now Rejected.');
     expect(button('Publish draft…')).toBeUndefined();
   });
+
+  it('RGWUX04 RGWUX05 opens the confirmation as an alert dialog that describes its consequence and returns focus', async () => {
+    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
+    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
+    confirmAnswer = false;
+    button('Publish draft…')?.click();
+    await settle();
+    expect(opened).toHaveLength(1);
+    expect(opened[0]).toMatchObject({
+      autoFocus: 'first-tabbable',
+      restoreFocus: true,
+      role: 'alertdialog',
+      ariaDescribedBy: CONFIRM_CONSEQUENCE_ID,
+    });
+  });
+
+  it('RGWUX04 sends nothing when the operator cancels the reject confirmation, and keeps the reason', async () => {
+    await render(detail('VALIDATED'));
+    const element: HTMLElement = fixture.nativeElement;
+    element.querySelector<HTMLInputElement>('input[type="radio"][value="SOURCE_DEFECT"]')?.click();
+    await fixture.whenStable();
+
+    confirmAnswer = false;
+    button('Reject draft…')?.click();
+    await settle();
+    await fixture.whenStable();
+    expect(asked).toHaveLength(1);
+    backend.expectNone(`${DRAFT}/reject`);
+    expect(element.querySelector<HTMLInputElement>('input[type="radio"]:checked')?.value).toBe('SOURCE_DEFECT');
+    expect(disabled('Reject draft…')).toBe(false);
+  });
+
+  it('RGWUX05 keeps reject draft focusable without a reason, announces why, and sends nothing on a click', async () => {
+    await render(detail('VALIDATED'));
+    const reject = button('Reject draft…');
+    expect(disabled('Reject draft…')).toBe(true);
+    expect(reject?.getAttribute('aria-describedby')).toBe('draft-reject-hint');
+    expect((fixture.nativeElement as HTMLElement).querySelector('#draft-reject-hint')?.textContent).toBe(
+      'Choose a reason before rejecting.',
+    );
+    reject?.click();
+    await settle();
+    expect(asked).toHaveLength(0);
+    backend.expectNone(`${DRAFT}/reject`);
+
+    (fixture.nativeElement as HTMLElement)
+      .querySelector<HTMLInputElement>('input[type="radio"][value="SOURCE_DEFECT"]')
+      ?.click();
+    await fixture.whenStable();
+    expect(button('Reject draft…')?.hasAttribute('aria-describedby')).toBe(false);
+    expect((fixture.nativeElement as HTMLElement).querySelector('#draft-reject-hint')).toBeNull();
+  });
+
+  it('RGWUX04 RGWUX05 keeps a busy publish button focusable and opens no second confirmation from it', async () => {
+    me.set(operator('publisher-1', 'CATALOG_PUBLISHER'));
+    await render(detail('HUMAN_APPROVED', [approval('reviewer-1')]));
+    confirmAnswer = true;
+    button('Publish draft…')?.click();
+    await settle();
+    await fixture.whenStable();
+    const command = backend.expectOne(`${DRAFT}/publish`);
+    expect(disabled('Publish draft…')).toBe(true);
+
+    button('Publish draft…')?.click();
+    await settle();
+    expect(asked).toHaveLength(1);
+
+    command.flush(answer('PUBLISHED'));
+    await settle();
+    backend.expectOne(DRAFT).flush(detail('PUBLISHED'));
+    await settle();
+    await fixture.whenStable();
+    expect(text()).toContain('Draft published.');
+  });
 });
```

```diff
diff --git a/web/src/app/features/drafts/publication-store.spec.ts b/web/src/app/features/drafts/publication-store.spec.ts
--- a/web/src/app/features/drafts/publication-store.spec.ts
+++ b/web/src/app/features/drafts/publication-store.spec.ts
@@ -149,6 +149,40 @@
     expect(store.result()).toEqual({ ok: true, message: 'Draft rejected.', findings: [] });
   });
 
+  it('RGWUX04 says the page may be out of date when the draft cannot be read after a command', async () => {
+    await opened('VALIDATED');
+    const done = store.run({ kind: 'approve' });
+    backend.expectOne(`${DRAFT}/approve`).flush(answer('HUMAN_APPROVED'));
+    await settle();
+    backend.expectOne(DRAFT).flush(null, { status: 503, statusText: 'Service Unavailable' });
+    await done;
+
+    expect(store.result()).toEqual({
+      ok: true,
+      message: 'Draft approved. The draft could not be read again, so this page may be out of date. Reload the page.',
+      findings: [],
+    });
+    expect(store.loadError()).not.toBeNull();
+    expect(store.busy()).toBe(false);
+  });
+
+  it('RGWUX04 keeps the failure and adds the same note when neither the command nor the read succeeds', async () => {
+    await opened('HUMAN_APPROVED');
+    const done = store.run({ kind: 'publish' });
+    backend
+      .expectOne(`${DRAFT}/publish`)
+      .flush({ status: 409, code: 'PUBLICATION_CONFLICT' }, { status: 409, statusText: 'Conflict' });
+    await settle();
+    backend.expectOne(DRAFT).flush(null, { status: 503, statusText: 'Service Unavailable' });
+    await done;
+
+    expect(store.result()?.ok).toBe(false);
+    expect(store.result()?.message).toMatch(
+      / The draft could not be read again, so this page may be out of date\. Reload the page\.$/,
+    );
+    expect(store.result()?.message).not.toContain('It is now');
+  });
+
   it('RGWUX04 sends one command at a time', async () => {
     await opened('VALIDATED');
     const first = store.run({ kind: 'approve' });
```

```diff
diff --git a/web/src/app/features/drafts/draft-actions.spec.ts b/web/src/app/features/drafts/draft-actions.spec.ts
--- a/web/src/app/features/drafts/draft-actions.spec.ts
+++ b/web/src/app/features/drafts/draft-actions.spec.ts
@@ -31,8 +31,20 @@
       publish: false,
       notes: [],
     });
-    expect(draftActions('DRAFT_AI_PROPOSED', REVIEWER, [])).toMatchObject({ validate: true, approve: false, reject: true });
-    expect(draftActions('VALIDATED', REVIEWER, [])).toMatchObject({ validate: false, approve: true, reject: true });
+    expect(draftActions('DRAFT_AI_PROPOSED', REVIEWER, [])).toEqual({
+      validate: true,
+      approve: false,
+      reject: true,
+      publish: false,
+      notes: [],
+    });
+    expect(draftActions('VALIDATED', REVIEWER, [])).toEqual({
+      validate: false,
+      approve: true,
+      reject: true,
+      publish: false,
+      notes: [],
+    });
     expect(draftActions('HUMAN_APPROVED', REVIEWER, [approval('reviewer-1')])).toEqual({
       validate: false,
       approve: false,
@@ -81,7 +93,13 @@
         notes: ['This draft is closed; no command applies to it.'],
       });
     }
-    expect(draftActions('VALIDATED', null, [])).toMatchObject({ validate: false, approve: false, reject: false });
+    expect(draftActions('VALIDATED', null, [])).toEqual({
+      validate: false,
+      approve: false,
+      reject: false,
+      publish: false,
+      notes: [],
+    });
   });
 
   it('RGWUX04 shows no command and no role note before the session answers', () => {
```

Create `web/src/app/features/drafts/drafts-page.spec.ts`:

```typescript
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, type TestRequest, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import type { DraftSummary } from '../../core/api/generated';
import { APP_CONFIG } from '../../core/config/app-config';
import { DraftsPage } from './drafts-page';

const API = 'https://api.example.test';
const DRAFTS = `${API}/v1/admin/catalog-drafts`;

function summary(draftId: string, sourceId: string): DraftSummary {
  return {
    draftId,
    state: 'DRAFT_AI_PROPOSED',
    version: 1,
    createdAt: '2026-12-01T08:30:00Z',
    sourceId,
    requestKey: 'r',
    parserId: 'ecfr-full-xml',
    unitCount: 4,
    sourcePublished: null,
    editionNote: 'Edition of 2026-11-01',
    proposalCounts: { aiProposed: 3, verifierFailed: 1, accepted: 0, rejected: 0 },
  };
}

const settle = () => new Promise((resolve) => setTimeout(resolve));

describe('DraftsPage', () => {
  let fixture: ComponentFixture<DraftsPage>;
  let backend: HttpTestingController;

  /** Renders the page and returns its first list request, which the test answers. */
  function render(): TestRequest {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: APP_CONFIG, useValue: { apiOrigin: API, firebaseApiKey: 'k', operatorTenantId: 't' } },
      ],
    });
    backend = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(DraftsPage);
    TestBed.tick();
    return backend.expectOne((request) => request.url === DRAFTS);
  }

  async function shown(): Promise<void> {
    await settle();
    await fixture.whenStable();
  }

  afterEach(() => backend.verify());

  const element = (): HTMLElement => fixture.nativeElement;
  const text = () => element().textContent ?? '';
  const more = () =>
    [...element().querySelectorAll('button')].find((b) => b.textContent?.trim() === 'Load more drafts');

  it('RGWUX01 lists drafts in a captioned table with links, counts and the creation time in UTC', async () => {
    const first = render();
    expect(first.request.params.get('limit')).toBe('25');
    expect(first.request.params.has('cursor')).toBe(false);
    first.flush({ items: [summary('d-1', 'ecfr-title45-hipaa')], nextCursor: null });
    await shown();

    expect(element().querySelector('caption')?.textContent).toBe('Drafts');
    const row = element().querySelector('tbody tr');
    expect(row?.querySelector('th a')?.getAttribute('href')).toBe('/drafts/d-1');
    expect([...(row?.querySelectorAll('td') ?? [])].map((cell) => cell.textContent?.trim())).toEqual([
      'Edition of 2026-11-01',
      'AI proposed',
      '3',
      '1',
      '2026-12-01 08:30',
    ]);
    expect(more()).toBeUndefined();
  });

  it('RGWUX01 says how a draft appears when there is none', async () => {
    render().flush({ items: [], nextCursor: null });
    await shown();
    expect(text()).toContain('No drafts yet. A draft appears here after a source is ingested.');
    expect(element().querySelector('table')).toBeNull();
  });

  it('RGWUX01 loads the next page with the cursor and appends it', async () => {
    render().flush({ items: [summary('d-1', 'nist-sp-800-53-r5')], nextCursor: 'c-2' });
    await shown();
    more()?.click();
    const next = backend.expectOne((request) => request.url === DRAFTS);
    expect(next.request.params.get('cursor')).toBe('c-2');
    next.flush({ items: [summary('d-2', 'ecfr-title45-hipaa')], nextCursor: null });
    await shown();

    expect([...element().querySelectorAll('tbody th a')].map((link) => link.textContent)).toEqual([
      'nist-sp-800-53-r5',
      'ecfr-title45-hipaa',
    ]);
    expect(more()).toBeUndefined();
  });

  it('RGWUX01 shows a failed read as an alert, not as an empty list', async () => {
    render().flush(null, { status: 503, statusText: 'Service Unavailable' });
    await shown();
    expect(element().querySelector('[role="alert"]')).not.toBeNull();
    expect(text()).not.toContain('No drafts yet.');
  });
});
```

- [ ] **Step 2: Run them to see them fail**

Run: `npm --prefix web test`
Expected: FAIL. Among the failures:
- the workbench's hint, heading and role-note tests;
- the draft page's focusable-while-disabled, hint and busy-publish tests;
- both `publication-store.spec.ts` re-read tests.

The `draft-actions.spec.ts` and `drafts-page.spec.ts` tests pass already: they pin behavior that exists. Record the failing titles for the evidence.

- [ ] **Step 3: Change the pages and the store**

```diff
diff --git a/web/src/app/features/proposals/workbench-page.ts b/web/src/app/features/proposals/workbench-page.ts
--- a/web/src/app/features/proposals/workbench-page.ts
+++ b/web/src/app/features/proposals/workbench-page.ts
@@ -76,6 +76,8 @@
     });
   });
   protected readonly isReviewer = computed(() => this.auth.me()?.roles.includes('CATALOG_REVIEWER') ?? false);
+  /** The role note waits for the session: before /v1/me answers, nobody is known to lack the role. */
+  protected readonly roleNote = computed(() => this.auth.me() !== null && !this.isReviewer());
   /** Only a reviewer can decide, and only while the draft is still collecting AI proposals. */
   private readonly canDecide = computed(
     () => this.isReviewer() && this.store.draft()?.draft.state === 'DRAFT_AI_PROPOSED',
@@ -116,9 +118,10 @@
     }
   }
 
+  /** Reject also stays focusable while disabled so its hint is announced; a click then does nothing. */
   protected reject(): void {
     const reason = this.reason();
-    if (reason !== null) {
+    if (reason !== null && !this.store.busy()) {
       void this.run({ kind: 'reject', reason });
     }
   }
```

```diff
diff --git a/web/src/app/features/proposals/workbench-page.html b/web/src/app/features/proposals/workbench-page.html
--- a/web/src/app/features/proposals/workbench-page.html
+++ b/web/src/app/features/proposals/workbench-page.html
@@ -1,7 +1,12 @@
 <p>
   <a [routerLink]="['/drafts', draftId(), 'proposals']">Back to the proposals</a>
 </p>
-<h1 #heading tabindex="-1">Review proposal</h1>
+<h1 #heading tabindex="-1">
+  Review proposal
+  @if (store.proposal(); as named) {
+    for <code>{{ named.unitLocator }}</code>
+  }
+</h1>
 
 @if (store.loadError(); as error) {
   <p class="error" role="alert">{{ error.message }}</p>
@@ -159,15 +164,25 @@
                   <mat-radio-button [value]="option.code">{{ option.label }}</mat-radio-button>
                 }
               </mat-radio-group>
-              <button mat-stroked-button type="button" [disabled]="reason() === null || store.busy()" (click)="reject()">
+              <button
+                mat-stroked-button
+                type="button"
+                [disabled]="reason() === null || store.busy()"
+                disabledInteractive
+                [attr.aria-describedby]="reason() === null ? 'reject-hint' : null"
+                (click)="reject()"
+              >
                 Reject proposal
               </button>
+              @if (reason() === null) {
+                <p id="reject-hint">Choose a reason before rejecting.</p>
+              }
             </fieldset>
           }
         </div>
       } @else {
         <p>No decision can be made here: {{ statusLabel(proposal.status) }}, draft {{ stateLabel(detail.draft.state) }}.</p>
-        @if (!isReviewer()) {
+        @if (roleNote()) {
           <p>Accepting and rejecting proposals need the catalog reviewer role.</p>
         }
       }
```

```diff
diff --git a/web/src/app/features/drafts/draft-page.ts b/web/src/app/features/drafts/draft-page.ts
--- a/web/src/app/features/drafts/draft-page.ts
+++ b/web/src/app/features/drafts/draft-page.ts
@@ -75,12 +75,17 @@
     });
   }
 
+  /** The command buttons stay focusable while disabled (busy, or no reason yet); a click then does nothing. */
   protected validate(): void {
-    void this.run({ kind: 'validate' });
+    if (!this.store.busy()) {
+      void this.run({ kind: 'validate' });
+    }
   }
 
   protected approve(): void {
-    void this.run({ kind: 'approve' });
+    if (!this.store.busy()) {
+      void this.run({ kind: 'approve' });
+    }
   }
 
   protected chooseReason(value: RejectReason): void {
@@ -88,6 +93,9 @@
   }
 
   protected async publish(): Promise<void> {
+    if (this.store.busy()) {
+      return;
+    }
     const source = this.store.draft()?.draft.sourceId ?? '';
     const confirmed = await this.confirm({
       title: `Publish the draft of ${source}?`,
@@ -104,7 +112,7 @@
   protected async reject(): Promise<void> {
     const reason = this.reason();
     const source = this.store.draft()?.draft.sourceId ?? '';
-    if (reason === null) {
+    if (reason === null || this.store.busy()) {
       return;
     }
     const confirmed = await this.confirm({
```

```diff
diff --git a/web/src/app/features/drafts/draft-page.html b/web/src/app/features/drafts/draft-page.html
--- a/web/src/app/features/drafts/draft-page.html
+++ b/web/src/app/features/drafts/draft-page.html
@@ -74,13 +74,19 @@
       @if (anyAction()) {
         <div class="actions">
           @if (actions.validate) {
-            <button mat-flat-button type="button" [disabled]="store.busy()" (click)="validate()">Validate draft</button>
+            <button mat-flat-button type="button" [disabled]="store.busy()" disabledInteractive (click)="validate()">
+              Validate draft
+            </button>
           }
           @if (actions.approve) {
-            <button mat-flat-button type="button" [disabled]="store.busy()" (click)="approve()">Approve draft</button>
+            <button mat-flat-button type="button" [disabled]="store.busy()" disabledInteractive (click)="approve()">
+              Approve draft
+            </button>
           }
           @if (actions.publish) {
-            <button mat-flat-button type="button" [disabled]="store.busy()" (click)="publish()">Publish draft…</button>
+            <button mat-flat-button type="button" [disabled]="store.busy()" disabledInteractive (click)="publish()">
+              Publish draft…
+            </button>
           }
           @if (actions.reject) {
             <fieldset>
@@ -98,10 +104,15 @@
                 mat-stroked-button
                 type="button"
                 [disabled]="reason() === null || store.busy()"
+                disabledInteractive
+                [attr.aria-describedby]="reason() === null ? 'draft-reject-hint' : null"
                 (click)="reject()"
               >
                 Reject draft…
               </button>
+              @if (reason() === null) {
+                <p id="draft-reject-hint">Choose a reason before rejecting.</p>
+              }
             </fieldset>
           }
         </div>
```

```diff
diff --git a/web/src/app/features/drafts/publication-store.ts b/web/src/app/features/drafts/publication-store.ts
--- a/web/src/app/features/drafts/publication-store.ts
+++ b/web/src/app/features/drafts/publication-store.ts
@@ -26,6 +26,9 @@
   publish: 'Draft published.',
   reject: 'Draft rejected.',
 };
+
+/** Added to any result when the draft could not be read after the command, so the page may show it out of date. */
+export const NOT_REREAD = 'The draft could not be read again, so this page may be out of date. Reload the page.';
 
 /**
  * The draft page's state, provided by the page. Like the review store, every command is followed by a fresh read and
@@ -77,7 +80,8 @@
     if (generation !== this.generation) {
       return;
     }
-    this.result.set(this.outcome(command, answer, failure, fresh));
+    const outcome = this.outcome(command, answer, failure, fresh);
+    this.result.set(fresh ? outcome : { ...outcome, message: `${outcome.message} ${NOT_REREAD}`.trim() });
     this.busy.set(false);
   }
 
```

```diff
diff --git a/web/.gitignore b/web/.gitignore
--- a/web/.gitignore
+++ b/web/.gitignore
@@ -5,3 +5,5 @@
 playwright-report
 test-results-journey
 playwright-report-journey
+/coverage
+/out-tsc
```

- [ ] **Step 4: Run every offline web check**

Run: `npm --prefix web run lint`, `npm --prefix web run lint:rules`, `npm --prefix web test`, `npm --prefix web run build`, then (Docker, sandbox off) `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image` and `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`.
Expected:
- PASS, with 97 unit tests in 20 files and 18 fake Playwright tests;
- the initial bundle under the 700 kB warning; record its size.

- [ ] **Step 5: Commit**

```bash
git add web/src/app/features/proposals/workbench-page.ts
git add web/src/app/features/proposals/workbench-page.html
git add web/src/app/features/proposals/workbench-page.spec.ts
git add web/src/app/features/drafts/draft-page.ts
git add web/src/app/features/drafts/draft-page.html
git add web/src/app/features/drafts/draft-page.spec.ts
git add web/src/app/features/drafts/publication-store.ts
git add web/src/app/features/drafts/publication-store.spec.ts
git add web/src/app/features/drafts/draft-actions.spec.ts
git add web/src/app/features/drafts/drafts-page.spec.ts
git add web/.gitignore
git commit -m "Keep disabled commands focusable with their hint, name the proposal, and close the RGW-4 review items"
```

### Task 3: comply-web, COMPLY_WEB_ORIGINS and the dev AI settings in Terraform

**Files:**
- Create: `infra/terraform/modules/cloudrun-web/main.tf`
- Modify:
  - `infra/terraform/modules/comply-stack/main.tf`;
  - `infra/terraform/modules/iam/main.tf`;
  - `infra/terraform/modules/project-services/main.tf`;
  - `infra/terraform/env/dev/main.tf` and `infra/terraform/env/prod/main.tf`;
  - `platform/comply-api/src/main/resources/application.yaml`.
- Test: `platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java`

**Interfaces:**
- Consumes:
  - `module.iam.emails` (map by runtime name);
  - `module.api.uri`;
  - the existing `InfraPolicyTest` helpers `block`, `assertSetting` and `RepoPaths`.
- Produces:
  - module `cloudrun-web`: variables `project_id`, `region`, `name`, `image`, `service_account_email`, `origin`, `max_instances` and `env`; outputs `name` and `uri`;
  - `comply-stack` variables `web_image`, `firebase_api_key`, `operator_idp_tenant_id`, `ai_proposals_enabled`, `ai_model_id`, `ai_cost_input_micros_per_1k`, `ai_cost_output_micros_per_1k` and `allow_sample_draft`, and output `web_uri`;
  - `env/dev` output `web_uri`.

- [ ] **Step 1: Write the failing tests**

Apply to `InfraPolicyTest.java` (two tests, inserted before the `GCP-01` test):

```diff
diff --git a/platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java b/platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
--- a/platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
+++ b/platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
@@ -264,6 +264,107 @@
     }
 
     @Test
+    @Tag("RGW-TF-01")
+    void RGWTF01_comply_webRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin() throws IOException {
+        String web = module("cloudrun-web");
+        String service = block(web, "resource \"google_cloud_run_v2_service\" \"this\"");
+        String stack = module("comply-stack");
+        String webModule = block(stack, "module \"web\"");
+        String webEnv = block(webModule, "env = {");
+
+        // The module: public static pages, 128 MiB, scales to zero, digest-pinned, no secrets, no VPC, no database.
+        assertSetting(service, "ingress", "\"INGRESS_TRAFFIC_ALL\"");
+        assertSetting(service, "invoker_iam_disabled", "true");
+        assertSetting(service, "service_account", "var.service_account_email");
+        assertSetting(block(service, "scaling {"), "min_instance_count", "0");
+        assertSetting(block(service, "scaling {"), "max_instance_count", "var.max_instances");
+        assertSetting(block(service, "limits = {"), "memory", "\"128Mi\"");
+        assertSetting(block(service, "ports {"), "container_port", "8080");
+        assertThat(web).contains("@sha256:[0-9a-f]{64}$", "var.max_instances >= 1 && var.max_instances <= 4")
+                .doesNotContain("secret_key_ref", "value_source", "vpc_access", "cloud_sql_instance", "volumes");
+        assertSetting(block(block(service, "lifecycle {"), "postcondition {"), "condition",
+                "contains(self.urls, var.origin)");
+        assertSetting(block(web, "output \"uri\""), "value",
+                "one([for url in google_cloud_run_v2_service.this.urls : url if url == var.origin])");
+
+        // The stack: its own keyless account with no roles, and the three page settings only.
+        assertSetting(webModule, "source", "\"../cloudrun-web\"");
+        assertSetting(webModule, "image", "var.web_image");
+        assertSetting(webModule, "service_account_email", "module.iam.emails[\"web\"]");
+        assertSetting(webModule, "origin", "local.web_origin");
+        assertSetting(webEnv, "COMPLY_API_ORIGIN", "module.api.uri");
+        assertSetting(webEnv, "COMPLY_FIREBASE_API_KEY", "var.firebase_api_key");
+        assertSetting(webEnv, "COMPLY_OPERATOR_TENANT_ID", "var.operator_idp_tenant_id");
+        assertThat(webEnv.lines().filter(l -> l.contains("="))).hasSize(3);
+        assertThat(webModule).doesNotContain("env_from_sm", "module.secrets", "cloudsql", "vpc");
+        assertSetting(module("iam"), "web", "[]");
+        assertThat(module("iam")).contains("toset([\"api\", \"ingestion\", \"scan\", \"web\"])");
+        assertThat(block(stack, "variable \"firebase_api_key\"")).contains("sensitive   = true");
+
+        // The API allows exactly that origin, and Terraform derives it before comply-web exists.
+        assertSetting(block(block(stack, "module \"api\""), "env = {"), "COMPLY_WEB_ORIGINS", "local.web_origin");
+        assertSetting(block(stack, "locals {"), "web_origin",
+                "\"https://comply-web-${data.google_project.this.number}.${var.region}.run.app\"");
+        assertThat(Files.readString(RepoPaths.platformRoot()
+                .resolve("comply-api/src/main/resources/application.yaml")))
+                .contains("origins: ${COMPLY_WEB_ORIGINS:}");
+
+        assertSetting(block(stack, "output \"web_uri\""), "value", "module.web.uri");
+        for (String name : List.of("dev", "prod")) {
+            String env = env(name);
+            String stackBlock = block(env, "module \"stack\"");
+            assertSetting(stackBlock, "web_image", "var.web_image");
+            assertSetting(stackBlock, "firebase_api_key", "var.firebase_api_key");
+            assertSetting(stackBlock, "operator_idp_tenant_id", "var.operator_idp_tenant_id");
+            assertThat(block(env, "variable \"firebase_api_key\"")).contains("sensitive = true");
+            assertSetting(block(env, "output \"web_uri\""), "value", "module.stack.web_uri");
+        }
+    }
+
+    @Test
+    @Tag("RGW-TF-01")
+    void RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn() throws IOException {
+        String stack = module("comply-stack");
+        String apiEnv = block(block(stack, "module \"api\""), "env = {");
+        String vertex = block(stack, "resource \"google_project_iam_member\" \"api_uses_vertex_ai\"");
+
+        assertSetting(block(stack, "variable \"ai_proposals_enabled\""), "default", "false");
+        assertSetting(block(stack, "variable \"ai_model_id\""), "default", "\"\"");
+        assertSetting(block(stack, "variable \"allow_sample_draft\""), "default", "false");
+        assertSetting(apiEnv, "COMPLY_AI_PROPOSALS_ENABLED", "tostring(var.ai_proposals_enabled)");
+        assertSetting(apiEnv, "COMPLY_AI_VERTEX_PROJECT", "var.project_id");
+        assertSetting(apiEnv, "COMPLY_AI_VERTEX_LOCATION", "var.region");
+        assertSetting(apiEnv, "COMPLY_AI_VERTEX_MODEL_ID", "var.ai_model_id");
+        assertSetting(apiEnv, "COMPLY_AI_COST_INPUT_MICROS_PER_1K", "tostring(var.ai_cost_input_micros_per_1k)");
+        assertSetting(apiEnv, "COMPLY_AI_COST_OUTPUT_MICROS_PER_1K", "tostring(var.ai_cost_output_micros_per_1k)");
+        assertThat(block(block(stack, "module \"scan_worker\""), "env = {")).doesNotContain("COMPLY_AI_");
+
+        // Only the API's account calls Vertex AI, and only while the flag is on and a model is named.
+        assertSetting(vertex, "count", "var.ai_proposals_enabled ? 1 : 0");
+        assertSetting(vertex, "role", "\"roles/aiplatform.user\"");
+        assertSetting(vertex, "member", "\"serviceAccount:${module.iam.emails[\"api\"]}\"");
+        assertSetting(block(vertex, "precondition {"), "condition", "var.ai_model_id != \"\"");
+        assertThat(allTerraform().split(Pattern.quote("roles/aiplatform"), -1).length - 1).isEqualTo(1);
+        assertThat(module("project-services")).contains("\"aiplatform.googleapis.com\"");
+
+        // The cost rates come from Terraform, with the old literals as defaults.
+        assertThat(Files.readString(RepoPaths.platformRoot()
+                .resolve("comply-api/src/main/resources/application.yaml")))
+                .contains("input-micros-per-1k: ${COMPLY_AI_COST_INPUT_MICROS_PER_1K:300}",
+                        "output-micros-per-1k: ${COMPLY_AI_COST_OUTPUT_MICROS_PER_1K:2500}");
+
+        // The sample-draft step is allowed on dev only; prod never sets an AI or sample setting.
+        assertSetting(block(block(stack, "module \"bootstrap_job\""), "env = {"), "COMPLY_ALLOW_SAMPLE_DRAFT",
+                "tostring(var.allow_sample_draft)");
+        String dev = env("dev");
+        assertSetting(block(dev, "module \"stack\""), "allow_sample_draft", "true");
+        assertSetting(block(dev, "module \"stack\""), "ai_proposals_enabled", "var.ai_proposals_enabled");
+        assertSetting(block(dev, "variable \"ai_proposals_enabled\""), "default", "false");
+        assertSetting(block(dev, "variable \"ai_model_id\""), "default", "\"\"");
+        assertThat(env("prod")).doesNotContain("ai_proposals_enabled", "ai_model_id", "ai_cost_", "allow_sample_draft");
+    }
+
+    @Test
     @Tag("GCP-01")
     @Tag("GCP-09")
     void GCP01_GCP09_cloudRunServicesCanScaleToZeroAreBoundedAndRequireDigestPinnedImages() throws IOException {
```

- [ ] **Step 2: Run them to see them fail**

Run the narrow `InfraPolicyTest` command.
Expected: FAIL in both `RGWTF01_` tests: `modules/cloudrun-web/main.tf` does not exist, and the stack has no `web_origin`. The other 22 tests pass.

- [ ] **Step 3: Add the web module**

Create `infra/terraform/modules/cloudrun-web/main.tf`:

```hcl
# implements: RGW-TF-01
# comply-web: the operator workbench's static pages on nginx (RGW spec section 1 decision 2, section 7). Public like
# any web page: the pages hold no data, and every API call carries the operator's own Identity Platform token, which
# the API checks. No VPC access, no secrets, no database; scales to zero.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "name" {
  type    = string
  default = "comply-web"
}

variable "image" {
  type        = string
  description = "Immutable image reference pinned by digest"
  validation {
    condition     = can(regex("@sha256:[0-9a-f]{64}$", var.image))
    error_message = "image must be pinned by digest (…@sha256:<64 hex>)."
  }
}

variable "service_account_email" {
  type = string
}

variable "origin" {
  type        = string
  description = "The service's expected https origin, which the API allows through CORS; checked after apply"
  validation {
    condition     = can(regex("^https://[a-z0-9.-]+$", var.origin))
    error_message = "origin must be an https origin without a path or trailing slash."
  }
}

variable "max_instances" {
  type    = number
  default = 2
  validation {
    condition     = var.max_instances >= 1 && var.max_instances <= 4
    error_message = "max_instances must be between 1 and 4."
  }
}

variable "env" {
  type        = map(string)
  description = "COMPLY_API_ORIGIN, COMPLY_FIREBASE_API_KEY and COMPLY_OPERATOR_TENANT_ID (web/nginx/05-comply-config.sh)"
  validation {
    condition = alltrue([for k in ["COMPLY_API_ORIGIN", "COMPLY_FIREBASE_API_KEY", "COMPLY_OPERATOR_TENANT_ID"] :
    contains(keys(var.env), k)])
    error_message = "env must set COMPLY_API_ORIGIN, COMPLY_FIREBASE_API_KEY and COMPLY_OPERATOR_TENANT_ID."
  }
}

resource "google_cloud_run_v2_service" "this" {
  project  = var.project_id
  name     = var.name
  location = var.region
  ingress  = "INGRESS_TRAFFIC_ALL"
  # Static pages for a browser: no invoker check. The pages hold no data; the API authenticates every call.
  invoker_iam_disabled = true

  template {
    service_account                  = var.service_account_email
    max_instance_request_concurrency = 80
    execution_environment            = "EXECUTION_ENVIRONMENT_GEN1"

    scaling {
      min_instance_count = 0
      max_instance_count = var.max_instances
    }

    containers {
      image = var.image

      ports {
        container_port = 8080
      }

      resources {
        cpu_idle = true
        limits = {
          cpu    = "1"
          memory = "128Mi"
        }
      }

      dynamic "env" {
        for_each = var.env
        content {
          name  = env.key
          value = env.value
        }
      }

      startup_probe {
        period_seconds    = 2
        failure_threshold = 15
        tcp_socket {
          port = 8080
        }
      }
    }
  }

  lifecycle {
    postcondition {
      condition     = contains(self.urls, var.origin)
      error_message = "the service's URLs do not include var.origin, so the API's COMPLY_WEB_ORIGINS would not match."
    }
  }
}

output "name" {
  value = google_cloud_run_v2_service.this.name
}

# The deterministic URL, the one origin the API allows. The service's own `uri` is its older hashed URL, which the API
# would refuse, so operators must use this one.
output "uri" {
  value = one([for url in google_cloud_run_v2_service.this.urls : url if url == var.origin])
}
```

- [ ] **Step 4: Wire the stack, accounts, services and environments**

```diff
diff --git a/infra/terraform/modules/comply-stack/main.tf b/infra/terraform/modules/comply-stack/main.tf
--- a/infra/terraform/modules/comply-stack/main.tf
+++ b/infra/terraform/modules/comply-stack/main.tf
@@ -1,4 +1,4 @@
-# implements: GCP-10, REL-09, TF-08, SEC-21, GCP-02, GCP-06, GCP-03, GCP-04, REL-06, OBS-12, OBS-19, SEC-05, DATA-14, FR-14, DATA-42, SEC-01, SCAN-23, DEC-IDP, GCP-08
+# implements: GCP-10, REL-09, TF-08, SEC-21, GCP-02, GCP-06, GCP-03, GCP-04, REL-06, OBS-12, OBS-19, SEC-05, DATA-14, FR-14, DATA-42, SEC-01, SCAN-23, DEC-IDP, GCP-08, RGW-TF-01, RGW-OPS-01
 terraform {
   required_providers {
     google = { source = "hashicorp/google" }
@@ -38,6 +38,64 @@
   type        = string
   default     = ""
   description = "The operator's Comply tenant ID; empty until its row exists (P5b deploy step 8)"
+}
+
+variable "web_image" {
+  type        = string
+  description = "The comply-web image (web/Dockerfile), pinned by digest"
+}
+
+variable "firebase_api_key" {
+  type        = string
+  sensitive   = true
+  description = "The project's browser API key for Identity Platform sign-in; public in every page, never a secret"
+  validation {
+    condition     = can(regex("^[A-Za-z0-9_-]{1,128}$", var.firebase_api_key))
+    error_message = "firebase_api_key must match ^[A-Za-z0-9_-]{1,128}$ (web/nginx/05-comply-config.sh)."
+  }
+}
+
+variable "operator_idp_tenant_id" {
+  type        = string
+  description = "The operators' Identity Platform tenant ID (not the Comply operator_tenant_id UUID)"
+  validation {
+    condition     = can(regex("^[A-Za-z0-9_-]{1,128}$", var.operator_idp_tenant_id))
+    error_message = "operator_idp_tenant_id must match ^[A-Za-z0-9_-]{1,128}$ (web/nginx/05-comply-config.sh)."
+  }
+}
+
+variable "ai_proposals_enabled" {
+  type        = bool
+  default     = false
+  description = "Turns on the AI proposal endpoints and the API's Vertex AI access; each change is its own approved apply"
+}
+
+variable "ai_model_id" {
+  type        = string
+  default     = ""
+  description = "The Vertex AI model ID for AI proposals; required when ai_proposals_enabled"
+  validation {
+    condition     = var.ai_model_id == "" || can(regex("^[a-z0-9][a-z0-9.-]{0,99}$", var.ai_model_id))
+    error_message = "ai_model_id must be empty or a Vertex AI model ID such as gemini-x.y-flash."
+  }
+}
+
+variable "ai_cost_input_micros_per_1k" {
+  type        = number
+  default     = 300
+  description = "Recorded cost per 1,000 input tokens, in micro-dollars (the model's list price; RGW-5 cost table)"
+}
+
+variable "ai_cost_output_micros_per_1k" {
+  type        = number
+  default     = 2500
+  description = "Recorded cost per 1,000 output tokens, in micro-dollars (the model's list price; RGW-5 cost table)"
+}
+
+variable "allow_sample_draft" {
+  type        = bool
+  default     = false
+  description = "Lets the comply-db-bootstrap job's sample-draft step run (dev only, RGW-5)"
 }
 
 variable "sql_tier" {
@@ -173,6 +231,16 @@
 # email. No role is bound to allUsers or allAuthenticatedUsers. The worker keeps its invoker check.
 # Actuator (health, info, prometheus) listens on the internal management port (COMPLY_MANAGEMENT_PORT, default 8081),
 # which Cloud Run does not route; the startup and liveness probes use /readyz and /livez on the serving port.
+data "google_project" "this" {
+  project_id = var.project_id
+}
+
+locals {
+  # Cloud Run's deterministic URL (<service>-<project number>.<region>.run.app), known before comply-web exists, so
+  # the API's CORS allow-list and the web service can be created in one apply; module.web checks it after apply.
+  web_origin = "https://comply-web-${data.google_project.this.number}.${var.region}.run.app"
+}
+
 module "api" {
   source                = "../cloudrun-service"
   project_id            = var.project_id
@@ -208,6 +276,15 @@
     # The publisher's own login (docs/runbooks/review-publish.md); its password is a secret reference below.
     COMPLY_PUBLISHER_DB_URL  = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
     COMPLY_PUBLISHER_DB_USER = "comply_publisher"
+    # The workbench's origin, the only one CORS allows (RGW spec section 1 decision 2).
+    COMPLY_WEB_ORIGINS = local.web_origin
+    # AI proposals (RGW spec section 1 decision 3): off unless an approved apply turns them on.
+    COMPLY_AI_PROPOSALS_ENABLED         = tostring(var.ai_proposals_enabled)
+    COMPLY_AI_VERTEX_PROJECT            = var.project_id
+    COMPLY_AI_VERTEX_LOCATION           = var.region
+    COMPLY_AI_VERTEX_MODEL_ID           = var.ai_model_id
+    COMPLY_AI_COST_INPUT_MICROS_PER_1K  = tostring(var.ai_cost_input_micros_per_1k)
+    COMPLY_AI_COST_OUTPUT_MICROS_PER_1K = tostring(var.ai_cost_output_micros_per_1k)
   }
   # The migrator credential reaches the API only as a Secret Manager reference (never as a plain env value), and the
   # login is distinct from COMPLY_DB_USER. Flyway currently runs at API startup (Task 12), hence this wiring.
@@ -220,6 +297,35 @@
     COMPLY_RELAY_DB_PASSWORD     = module.secrets.ids["comply-db-relay-credential"]
     COMPLY_DISPOSER_DB_PASSWORD  = module.secrets.ids["comply-db-disposer-credential"]
     COMPLY_PUBLISHER_DB_PASSWORD = module.secrets.ids["comply-db-publisher-credential"]
+  }
+}
+
+# The API calls Vertex AI as its own service account only while AI proposals are on.
+resource "google_project_iam_member" "api_uses_vertex_ai" {
+  count   = var.ai_proposals_enabled ? 1 : 0
+  project = var.project_id
+  role    = "roles/aiplatform.user"
+  member  = "serviceAccount:${module.iam.emails["api"]}"
+
+  lifecycle {
+    precondition {
+      condition     = var.ai_model_id != ""
+      error_message = "ai_proposals_enabled needs ai_model_id."
+    }
+  }
+}
+
+module "web" {
+  source                = "../cloudrun-web"
+  project_id            = var.project_id
+  region                = var.region
+  image                 = var.web_image
+  service_account_email = module.iam.emails["web"]
+  origin                = local.web_origin
+  env = {
+    COMPLY_API_ORIGIN         = module.api.uri
+    COMPLY_FIREBASE_API_KEY   = var.firebase_api_key
+    COMPLY_OPERATOR_TENANT_ID = var.operator_idp_tenant_id
   }
 }
 
@@ -294,6 +400,8 @@
   env = {
     COMPLY_DB_HOST = module.cloudsql.private_ip
     PGSSLMODE      = "require"
+    # Only the sample-draft step reads it (RGW-5, dev only).
+    COMPLY_ALLOW_SAMPLE_DRAFT = tostring(var.allow_sample_draft)
   }
   env_from_sm = {
     COMPLY_DB_ADMIN_PASSWORD     = module.secrets.ids["comply-db-admin-credential"]
@@ -507,6 +615,10 @@
   value = module.api.uri
 }
 
+output "web_uri" {
+  value = module.web.uri
+}
+
 output "dlq_subscription_id" {
   value = module.pubsub.dlq_subscription_id
 }
```

```diff
diff --git a/infra/terraform/modules/iam/main.tf b/infra/terraform/modules/iam/main.tf
--- a/infra/terraform/modules/iam/main.tf
+++ b/infra/terraform/modules/iam/main.tf
@@ -1,4 +1,4 @@
-# implements: SEC-21, GCP-10, GCP-11, GCP-02
+# implements: SEC-21, GCP-10, GCP-11, GCP-02, RGW-TF-01
 # One service account per workload; predefined least-privilege roles only; no keys are ever created.
 terraform {
   required_providers {
@@ -22,6 +22,8 @@
     # Holds no project role; its only grants are run.invoker on the ingestion job (modules/scheduler) and on the API
     # service, for the outbox drain (modules/comply-stack).
     scheduler = []
+    # comply-web serves static pages and calls nothing in Google Cloud; Cloud Run collects its stdout logs itself.
+    web = []
   }
   bindings = flatten([
     for account, roles in local.roles : [for role in roles : { account = account, role = role }]
@@ -44,7 +46,7 @@
 
 # The deploy identity may deploy revisions that run as the runtime accounts, and nothing else.
 resource "google_service_account_iam_member" "deploy_acts_as_runtime" {
-  for_each           = toset(["api", "ingestion", "scan"])
+  for_each           = toset(["api", "ingestion", "scan", "web"])
   service_account_id = google_service_account.this[each.key].name
   role               = "roles/iam.serviceAccountUser"
   member             = "serviceAccount:${google_service_account.this["deploy"].email}"
```

```diff
diff --git a/infra/terraform/modules/project-services/main.tf b/infra/terraform/modules/project-services/main.tf
--- a/infra/terraform/modules/project-services/main.tf
+++ b/infra/terraform/modules/project-services/main.tf
@@ -11,6 +11,7 @@
 
 locals {
   services = [
+    "aiplatform.googleapis.com",
     "artifactregistry.googleapis.com",
     "cloudscheduler.googleapis.com",
     "cloudtrace.googleapis.com",
```

```diff
diff --git a/infra/terraform/env/dev/main.tf b/infra/terraform/env/dev/main.tf
--- a/infra/terraform/env/dev/main.tf
+++ b/infra/terraform/env/dev/main.tf
@@ -1,4 +1,4 @@
-# implements: GCP-10, REL-09, TF-08
+# implements: GCP-10, REL-09, TF-08, RGW-TF-01
 # Validate only (terraform init -backend=false && terraform validate). plan/apply require explicit human approval.
 terraform {
   required_version = ">= 1.6"
@@ -45,6 +45,39 @@
   default = ""
 }
 
+variable "web_image" {
+  type = string
+}
+
+variable "firebase_api_key" {
+  type      = string
+  sensitive = true
+}
+
+variable "operator_idp_tenant_id" {
+  type = string
+}
+
+variable "ai_proposals_enabled" {
+  type    = bool
+  default = false
+}
+
+variable "ai_model_id" {
+  type    = string
+  default = ""
+}
+
+variable "ai_cost_input_micros_per_1k" {
+  type    = number
+  default = 300
+}
+
+variable "ai_cost_output_micros_per_1k" {
+  type    = number
+  default = 2500
+}
+
 provider "google" {
   project = var.project_id
   region  = var.region
@@ -66,10 +99,26 @@
   max_connections           = 50
   api_max_instances         = 1
   scan_worker_max_instances = 1
+
+  # comply-web (RGW-5)
+  web_image              = var.web_image
+  firebase_api_key       = var.firebase_api_key
+  operator_idp_tenant_id = var.operator_idp_tenant_id
+
+  # Each change to the four AI settings is its own approved apply (RGW-5).
+  ai_proposals_enabled         = var.ai_proposals_enabled
+  ai_model_id                  = var.ai_model_id
+  ai_cost_input_micros_per_1k  = var.ai_cost_input_micros_per_1k
+  ai_cost_output_micros_per_1k = var.ai_cost_output_micros_per_1k
+  allow_sample_draft           = true
 }
 
 output "api_uri" {
   value = module.stack.api_uri
+}
+
+output "web_uri" {
+  value = module.stack.web_uri
 }
 
 output "dlq_subscription_id" {
```

```diff
diff --git a/infra/terraform/env/prod/main.tf b/infra/terraform/env/prod/main.tf
--- a/infra/terraform/env/prod/main.tf
+++ b/infra/terraform/env/prod/main.tf
@@ -1,4 +1,4 @@
-# implements: GCP-10, REL-09, TF-08
+# implements: GCP-10, REL-09, TF-08, RGW-TF-01
 # Validate only (terraform init -backend=false && terraform validate). plan/apply require explicit human approval.
 terraform {
   required_version = ">= 1.6"
@@ -50,6 +50,19 @@
   default = []
 }
 
+variable "web_image" {
+  type = string
+}
+
+variable "firebase_api_key" {
+  type      = string
+  sensitive = true
+}
+
+variable "operator_idp_tenant_id" {
+  type = string
+}
+
 provider "google" {
   project = var.project_id
   region  = var.region
@@ -72,10 +85,19 @@
   api_max_instances         = 3
   scan_worker_max_instances = 2
   notification_channels     = var.notification_channels
+
+  # comply-web (RGW-5)
+  web_image              = var.web_image
+  firebase_api_key       = var.firebase_api_key
+  operator_idp_tenant_id = var.operator_idp_tenant_id
 }
 
 output "api_uri" {
   value = module.stack.api_uri
+}
+
+output "web_uri" {
+  value = module.stack.web_uri
 }
 
 output "dlq_subscription_id" {
```

- [ ] **Step 5: Read the cost rates from the environment**

```diff
diff --git a/platform/comply-api/src/main/resources/application.yaml b/platform/comply-api/src/main/resources/application.yaml
--- a/platform/comply-api/src/main/resources/application.yaml
+++ b/platform/comply-api/src/main/resources/application.yaml
@@ -117,8 +117,8 @@
       model-id: ${COMPLY_AI_VERTEX_MODEL_ID:}
       timeout: PT30S
     cost:
-      input-micros-per-1k: 300
-      output-micros-per-1k: 2500
+      input-micros-per-1k: ${COMPLY_AI_COST_INPUT_MICROS_PER_1K:300}
+      output-micros-per-1k: ${COMPLY_AI_COST_OUTPUT_MICROS_PER_1K:2500}
   cost:
     runtime-micros-per-second: 30
   publisher-db:
```

- [ ] **Step 6: Validate offline and run the tests**

Run:
- the Terraform commands from Build commands: the scratch copy, `init -backend=false` with the plugin dir, `validate` for dev and prod, `fmt -check`;
- the narrow `InfraPolicyTest` command;
- `git status --short infra/terraform`.

Expected:
- `Success! The configuration is valid.` twice and no `fmt` output;
- 24 tests, 0 failures;
- `git status` shows only the files in this task, and the two `.terraform.lock.hcl` files exactly as before.

- [ ] **Step 7: Commit**

```bash
git add infra/terraform/modules/cloudrun-web/main.tf
git add infra/terraform/modules/comply-stack/main.tf
git add infra/terraform/modules/iam/main.tf
git add infra/terraform/modules/project-services/main.tf
git add infra/terraform/env/dev/main.tf
git add infra/terraform/env/prod/main.tf
git add platform/comply-api/src/main/resources/application.yaml
git add platform/comply-traceability-check/src/test/java/io/github/mjh5153/comply/trace/InfraPolicyTest.java
git commit -m "Define comply-web and the API's one web origin in Terraform, with dev-only AI settings that stay off"
```

### Task 4: The sample-draft and ai-usage bootstrap steps

**Files:**
- Modify: `infra/terraform/modules/comply-stack/db-bootstrap.sh`
- Test: `platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java`

**Interfaces:**
- Consumes: the script's `sql_as`, `require` and `UUID_RE`; the IT's existing runner for the script against a Testcontainers PostgreSQL migrated to V13.
- Produces:
  - `sample-draft <locator>` prints `sample|<draftId>|DRAFT_PARSED|<units>|<routed>`;
  - `ai-usage <draftId>` prints the `draft|`, `run|`, `usage|`, `total|` and `proposals|` lines that `ops/rgw5/cost_table.py` reads (Task 5).

- [ ] **Step 1: Write the failing tests**

```diff
diff --git a/platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java b/platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
--- a/platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
+++ b/platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
@@ -32,7 +32,7 @@
  * Runs infra/terraform/modules/comply-stack/db-bootstrap.sh inside a fresh postgres:16-alpine container, as the
  * comply-db-bootstrap Cloud Run job runs it: logins and passwords from the environment, never printed.
  */
-@Implements({"GCP-08", "GCP-10", "DEC-IDP"})
+@Implements({"GCP-08", "GCP-10", "DEC-IDP", "RGW-OPS-01"})
 // The login test runs first: it proves post-v1 refuses to run before Flyway V1 on the shared container.
 @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
 class DatabaseBootstrapIT {
@@ -86,14 +86,24 @@
     }
 
     static Container.ExecResult run(String step, Map<String, String> extra) throws Exception {
+        return run(List.of(step), extra);
+    }
+
+    /** A step with one argument (sample-draft, ai-usage), passed as its own word as gcloud --args passes it. */
+    static Container.ExecResult run(String step, String argument, Map<String, String> extra) throws Exception {
+        return run(List.of(step, argument), extra);
+    }
+
+    static Container.ExecResult run(List<String> arguments, Map<String, String> extra) throws Exception {
         List<String> command = new ArrayList<>(List.of("env", "COMPLY_DB_HOST=localhost", "PGSSLMODE=disable"));
         SECRETS.forEach((k, v) -> command.add(k + "=" + v));
         extra.forEach((k, v) -> command.add(k + "=" + v));
-        command.addAll(List.of("/bin/sh", IN_CONTAINER, step));
+        command.addAll(List.of("/bin/sh", IN_CONTAINER));
+        command.addAll(arguments);
         Container.ExecResult result = db.execInContainer(command.toArray(String[]::new));
         String output = result.getStdout() + result.getStderr();
         for (String value : SECRETS.values()) {
-            assertThat(output).as("%s output never holds a password", step).doesNotContain(value);
+            assertThat(output).as("%s output never holds a password", arguments.get(0)).doesNotContain(value);
         }
         return result;
     }
@@ -237,4 +247,177 @@
         assertThat(admin.sql("select count(*) from comply.catalog_draft").query(Long.class).single())
                 .as("read-only").isEqualTo(drafts);
     }
+
+    /** Inserts one SUCCEEDED ecfr-title45-hipaa run with the given units, as the P5b ingestion would. */
+    static UUID hipaaRun(JdbcClient admin, String requestKey, String processedAt, List<String[]> units) {
+        UUID run = UUID.randomUUID();
+        admin.sql("""
+                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
+                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
+                    edition_note, processed_at)
+                values (:run, 'ecfr-title45-hipaa', :key, :hash, 'ecfr-full-xml', 1, 'canonical/1', :registry,
+                    'SUCCEEDED', null, :count, 'eCFR edition', cast(:at as timestamptz))""")
+                .param("run", run).param("key", requestKey)
+                .param("hash", "sha256:" + run.toString().replace("-", "").repeat(2))
+                .param("registry", "sha256:" + "cd".repeat(32)).param("count", units.size()).param("at", processedAt)
+                .update();
+        int ordinal = 1;
+        for (String[] u : units) {
+            admin.sql("insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body) "
+                    + "values (:run, :locator, :parent, :ordinal, :kind, cast(:body as jsonb))")
+                    .param("run", run).param("locator", u[0]).param("parent", u[1]).param("ordinal", ordinal++)
+                    .param("kind", u[2]).param("body", "{\"text\": \"" + u[0] + "\"}").update();
+        }
+        return run;
+    }
+
+    /** A unit row: locator, parent locator (or null) and kind. */
+    static String[] unit(String locator, String parent, String kind) {
+        return new String[] {locator, parent, kind};
+    }
+
+    /** RGW-5 needs one DRAFT_PARSED HIPAA draft for its one AI run; the P5b draft is published. */
+    @Test
+    @Order(4)
+    @Tag("RGW-OPS-01")
+    void RGWOPS01_theSampleDraftStepCopiesOneHipaaSubtreeIntoANewDraftOnceAndOnlyWhenAllowed() throws Exception {
+        bootstrapped();
+        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
+        Map<String, String> allowed = Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "true");
+        String section = "ecfr:45/164/C/164.312";
+        String root = section + "(a)";
+
+        assertThat(run("sample-draft", root, Map.of()).getExitCode()).as("not allowed").isEqualTo(3);
+        assertThat(run("sample-draft", root, Map.of("COMPLY_ALLOW_SAMPLE_DRAFT", "TRUE")).getExitCode())
+                .as("only the exact value true").isEqualTo(3);
+        Container.ExecResult none = run("sample-draft", root, allowed);
+        assertThat(none.getExitCode()).as("no HIPAA run yet").isNotZero();
+        assertThat(none.getStderr()).contains("no SUCCEEDED ecfr-title45-hipaa run");
+
+        hipaaRun(admin, "title-45-old", "2026-11-01T00:00:00Z",
+                List.of(unit(section, "ecfr:45/164/C", "SECTION"), unit(root, section, "REQUIREMENT")));
+        List<String[]> units = new ArrayList<>(List.of(unit("ecfr:45/164", null, "PART"),
+                unit("ecfr:45/164/C", "ecfr:45/164", "SUBPART"), unit(section, "ecfr:45/164/C", "SECTION"),
+                unit(root, section, "REQUIREMENT"), unit(root + "(1)", root, "REQUIREMENT"),
+                unit(root + "(2)", root, "APPLICABILITY"), unit(root + "(2)(i)", root + "(2)", "REQUIREMENT"),
+                unit(root + "(note1)", root, "NOTE"), unit(section + "(b)", section, "REQUIREMENT"),
+                unit(section + "(c)", section, "REQUIREMENT")));
+        for (int i = 1; i <= 4; i++) {
+            units.add(unit(section + "(c)(" + i + ")", section + "(c)", "REQUIREMENT"));
+        }
+        UUID latest = hipaaRun(admin, "title-45", "2026-12-01T00:00:00Z", units);
+        long runs = admin.sql("select count(*) from comply.normalization_run").query(Long.class).single();
+
+        for (String bad : List.of("", "ecfr:45/160/A", root + ";x", "nist:ac-2", root + " " + root)) {
+            assertThat(run("sample-draft", bad, allowed).getExitCode()).as("[%s]", bad).isEqualTo(2);
+        }
+        assertThat(run("sample-draft", section + "(z)", allowed).getExitCode()).as("unknown locator").isNotZero();
+        Container.ExecResult tooMany = run("sample-draft", section + "(c)", allowed);
+        assertThat(tooMany.getExitCode()).as("5 routed units exceed the budget bound").isNotZero();
+        assertThat(tooMany.getStderr()).contains("1 to 4 REQUIREMENT or APPLICABILITY units, found 5");
+        assertThat(admin.sql("select count(*) from comply.normalization_run").query(Long.class).single())
+                .as("refusals write nothing").isEqualTo(runs);
+
+        Container.ExecResult made = run("sample-draft", root, allowed);
+
+        assertThat(made.getExitCode()).as(made.getStderr()).isZero();
+        List<String> lines = made.getStdout().lines().filter(l -> !l.isBlank()).toList();
+        assertThat(lines).hasSize(1);
+        assertThat(lines.get(0)).matches("sample\\|[0-9a-f-]{36}\\|DRAFT_PARSED\\|5\\|4");
+        UUID draft = UUID.fromString(lines.get(0).split("\\|")[1]);
+        Map<String, Object> sample = admin.sql("""
+                select r.run_id, r.request_key, r.parser_id, r.status, r.unit_count, r.registry_hash, r.content_hash,
+                       d.state, d.version
+                  from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
+                 where d.draft_id = :d""").param("d", draft).query().singleRow();
+        assertThat(sample).containsEntry("request_key", "rgw5-sample").containsEntry("parser_id", "ecfr-full-xml")
+                .containsEntry("status", "SUCCEEDED").containsEntry("unit_count", 5)
+                .containsEntry("registry_hash", "sha256:" + "cd".repeat(32)).containsEntry("state", "DRAFT_PARSED")
+                .containsEntry("version", 0L);
+        assertThat((String) sample.get("content_hash")).matches("sha256:[0-9a-f]{64}");
+        assertThat(admin.sql("""
+                select s.locator || '|' || coalesce(s.parent_locator, '-') || '|' || s.ordinal || '|' || s.kind
+                       || '|' || (s.body = o.body)
+                  from comply.normalized_unit s
+                  join comply.normalized_unit o on o.run_id = :latest and o.locator = s.locator
+                 where s.run_id = :run order by s.ordinal""")
+                .param("latest", latest).param("run", sample.get("run_id")).query(String.class).list())
+                .containsExactly(root + "|-|4|REQUIREMENT|true", root + "(1)|" + root + "|5|REQUIREMENT|true",
+                        root + "(2)|" + root + "|6|APPLICABILITY|true",
+                        root + "(2)(i)|" + root + "(2)|7|REQUIREMENT|true", root + "(note1)|" + root + "|8|NOTE|true");
+
+        Container.ExecResult again = run("sample-draft", root, allowed);
+        assertThat(again.getExitCode()).as("runs once").isNotZero();
+        assertThat(again.getStderr()).contains("a sample draft exists already");
+        assertThat(admin.sql("select count(*) from comply.normalization_run where request_key = 'rgw5-sample'")
+                .query(Long.class).single()).isEqualTo(1L);
+        assertThat(run("drafts", Map.of()).getStdout())
+                .contains("draft|" + draft + "|DRAFT_PARSED|ecfr-title45-hipaa|rgw5-sample|");
+    }
+
+    /** The RGW-5 cost table reads the AI run's recorded calls, tokens and cost; the database is private. */
+    @Test
+    @Order(5)
+    @Tag("RGW-OPS-01")
+    void RGWOPS01_theAiUsageStepReportsOneDraftsCallsTokensCostAndProposalsReadOnly() throws Exception {
+        bootstrapped();
+        JdbcClient admin = as("postgres", SECRETS.get("COMPLY_DB_ADMIN_PASSWORD"));
+        String locator = "ecfr:45/164/C/164.312(d)";
+        UUID normalizationRun = hipaaRun(admin, "ai-usage-test", "2026-12-02T00:00:00Z",
+                List.<String[]>of(unit(locator, null, "REQUIREMENT")));
+        UUID draft = UUID.randomUUID();
+        admin.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
+                + "values (:d, :r, 'DRAFT_AI_PROPOSED', 1, now())").param("d", draft).param("r", normalizationRun)
+                .update();
+        UUID agentRun = UUID.randomUUID();
+        admin.sql("""
+                insert into comply.agent_run (agent_run_id, draft_id, scope_type, agent_type, agent_version,
+                    tool_policy_version, state, reason, iterations, budget_outcome, started_at, ended_at)
+                values (:a, :d, 'SHARED_CATALOG', 'RULE_PROPOSAL_WORKFLOW', 1, 'tool-policy/1', 'STAGED', null, 1,
+                    'WITHIN', timestamptz '2026-12-07T10:00:00Z', timestamptz '2026-12-07T10:00:42Z')""")
+                .param("a", agentRun).param("d", draft).update();
+        List<UUID> inferences = new ArrayList<>();
+        Object[][] calls = {{"CHANGE_IMPACT", null, 1000, 200, 900L}, {"RULE_PROPOSAL", locator, 3000, 800, 2900L},
+                {"VERIFIER", locator, 2000, 100, 850L}};
+        for (Object[] c : calls) {
+            UUID id = UUID.randomUUID();
+            inferences.add(id);
+            admin.sql("""
+                    insert into comply.inference_run (inference_id, agent_run_id, scope_type, stage, unit_locator,
+                        model_id, prompt_version, input_hash, output_hash, schema_name, validation, status, failure,
+                        input_tokens, output_tokens, latency_ms, cost_micros, recorded_at)
+                    values (:id, :a, 'SHARED_CATALOG', :stage, :locator, 'model-x', 'rule-proposal.v1', :hash, :hash,
+                        'rule-proposal/1', 'VALID', 'SUCCEEDED', null, :in, :out, 1500, :cost, now())""")
+                    .param("id", id).param("a", agentRun).param("stage", c[0]).param("locator", c[1])
+                    .param("hash", "sha256:" + "ef".repeat(32)).param("in", c[2]).param("out", c[3])
+                    .param("cost", c[4]).update();
+        }
+        admin.sql("""
+                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
+                    body, body_hash, findings, inference_ids, staged_at)
+                values (:p, :d, :a, :locator, 'AI_PROPOSED', 0, '{}'::jsonb, :hash, '[]'::jsonb,
+                    cast(:ids as uuid[]), now())""")
+                .param("p", UUID.randomUUID()).param("d", draft).param("a", agentRun).param("locator", locator)
+                .param("hash", "sha256:" + "ab".repeat(32))
+                .param("ids", "{" + inferences.get(1) + "," + inferences.get(2) + "}").update();
+        long inferenceRows = admin.sql("select count(*) from comply.inference_run").query(Long.class).single();
+
+        Container.ExecResult usage = run("ai-usage", draft.toString(), Map.of());
+
+        assertThat(usage.getExitCode()).as(usage.getStderr()).isZero();
+        assertThat(usage.getStdout().lines().filter(l -> !l.isBlank())).containsExactly(
+                "draft|" + draft + "|DRAFT_AI_PROPOSED",
+                "run|" + agentRun + "|STAGED|-|1|WITHIN|42",
+                "usage|model-x|CHANGE_IMPACT|1|1000|200|900|1500",
+                "usage|model-x|RULE_PROPOSAL|1|3000|800|2900|1500",
+                "usage|model-x|VERIFIER|1|2000|100|850|1500",
+                "total|3|6000|1100|4650",
+                "proposals|AI_PROPOSED|1");
+        assertThat(usage.getStdout() + usage.getStderr()).doesNotContainIgnoringCase("password");
+        assertThat(admin.sql("select count(*) from comply.inference_run").query(Long.class).single())
+                .as("read-only").isEqualTo(inferenceRows);
+        for (String bad : List.of("", "not-a-uuid", draft.toString().toUpperCase(Locale.ROOT))) {
+            assertThat(run("ai-usage", bad, Map.of()).getExitCode()).as("[%s]", bad).isEqualTo(2);
+        }
+    }
 }
```

- [ ] **Step 2: Run them to see them fail**

Run the narrow integration test command (Docker, sandbox off).
Expected: FAIL in the two `RGWOPS01_` tests with the script's "unknown step" exit 2. The other three tests pass.

- [ ] **Step 3: Add the steps**

```diff
diff --git a/infra/terraform/modules/comply-stack/db-bootstrap.sh b/infra/terraform/modules/comply-stack/db-bootstrap.sh
--- a/infra/terraform/modules/comply-stack/db-bootstrap.sh
+++ b/infra/terraform/modules/comply-stack/db-bootstrap.sh
@@ -1,5 +1,5 @@
 #!/bin/sh
-# implements: GCP-08, GCP-10, DEC-IDP
+# implements: GCP-08, GCP-10, DEC-IDP, RGW-OPS-01
 # comply-db-bootstrap: database logins and tenant rows, run inside the VPC as the Cloud Run job comply-db-bootstrap
 # (spec 2026-12-02-phase-5b-deployment-design.md, 4.4). One step per execution:
 #   pre-v1   as postgres:        comply_migrator LOGIN CREATEROLE, its password, CREATE on the database
@@ -7,11 +7,17 @@
 #   tenants  as comply_migrator: ACTIVE comply.tenant rows and comply.idp_tenant mappings from COMPLY_BOOTSTRAP_TENANTS
 #   drafts   as comply_migrator, read-only: open catalog drafts with their source (review-publish runbook)
 #   counts   as comply_migrator, read-only: row counts, checksums and latest scan time (DATA-43 restore drill)
+#   sample-draft <locator>  as comply_migrator, dev only (COMPLY_ALLOW_SAMPLE_DRAFT=true): copies one HIPAA unit and
+#            its descendants from the latest SUCCEEDED ecfr-title45-hipaa run into a new run (request key
+#            rgw5-sample) and a DRAFT_PARSED draft, for the one RGW-5 AI run. Runs once; a second run is refused.
+#   ai-usage <draft id>     as comply_migrator, read-only: the draft's agent runs, model calls, tokens, cost and
+#            proposal counts (RGW-5 cost table)
 # Passwords come only from Secret Manager env references. psql reads them with \getenv, so they never appear in
-# this script, its arguments or its output. Every step can be rerun.
+# this script, its arguments or its output. Every step except sample-draft can be rerun.
 set -eu
 
 step="${1:-}"
+arg="${2:-}"
 : "${COMPLY_DB_HOST:?COMPLY_DB_HOST is not set}"
 export PGHOST="$COMPLY_DB_HOST"
 export PGPORT="${PGPORT:-5432}"
@@ -140,7 +146,7 @@
 SELECT 'draft|' || d.draft_id || '|' || d.state || '|' || r.source_id || '|' || r.request_key || '|'
        || to_char(d.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"')
   FROM comply.catalog_draft d JOIN comply.normalization_run r ON r.run_id = d.run_id
- WHERE d.state IN ('DRAFT_PARSED', 'VALIDATED', 'HUMAN_APPROVED')
+ WHERE d.state IN ('DRAFT_PARSED', 'DRAFT_AI_PROPOSED', 'VALIDATED', 'HUMAN_APPROVED')
  ORDER BY d.created_at;
 SQL
     ;;
@@ -181,8 +187,90 @@
 SQL
     done
     ;;
+  sample-draft)
+    require COMPLY_MIGRATOR_PASSWORD
+    if [ "${COMPLY_ALLOW_SAMPLE_DRAFT:-}" != "true" ]; then
+      echo "db-bootstrap: sample-draft is for dev only and needs COMPLY_ALLOW_SAMPLE_DRAFT=true" >&2
+      exit 3
+    fi
+    if ! printf '%s\n' "$arg" | grep -Eqx 'ecfr:45/164/[A-Za-z0-9.()/-]{1,200}'; then
+      echo "db-bootstrap: sample-draft needs a HIPAA locator argument (ecfr:45/164/...)" >&2
+      exit 2
+    fi
+    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v root="$arg" <<'SQL'
+SET client_min_messages = warning;
+-- A volatile raise: a constant failing cast would be folded, and so raised, at plan time even when no row matches.
+CREATE FUNCTION pg_temp.fail(msg text) RETURNS void LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION '%', msg; END $$;
+BEGIN;
+SELECT pg_temp.fail('a sample draft exists already')
+ WHERE EXISTS (SELECT 1 FROM comply.normalization_run
+                WHERE source_id = 'ecfr-title45-hipaa' AND request_key = 'rgw5-sample');
+CREATE TEMP TABLE sample_source ON COMMIT DROP AS
+SELECT * FROM comply.normalization_run
+ WHERE source_id = 'ecfr-title45-hipaa' AND status = 'SUCCEEDED' AND request_key <> 'rgw5-sample'
+ ORDER BY processed_at DESC, run_id LIMIT 1;
+SELECT pg_temp.fail('no SUCCEEDED ecfr-title45-hipaa run') WHERE NOT EXISTS (SELECT 1 FROM sample_source);
+CREATE TEMP TABLE sample_unit ON COMMIT DROP AS
+WITH RECURSIVE picked AS (
+  SELECT u.* FROM comply.normalized_unit u JOIN sample_source s ON s.run_id = u.run_id WHERE u.locator = :'root'
+  UNION ALL
+  SELECT c.* FROM comply.normalized_unit c JOIN picked p ON c.run_id = p.run_id AND c.parent_locator = p.locator
+)
+SELECT * FROM picked;
+SELECT count(*) AS units, count(*) FILTER (WHERE kind IN ('REQUIREMENT', 'APPLICABILITY')) AS routed
+  FROM sample_unit \gset
+-- 1 change-impact call plus at most 2 iterations x (proposal + verifier) per routed unit must fit RunBudget.DEFAULT
+-- (80 calls, 120 s); 4 routed units is at most 17 calls.
+SELECT pg_temp.fail('the locator must hold 1 to 4 REQUIREMENT or APPLICABILITY units, found ' || :routed)
+ WHERE :routed NOT BETWEEN 1 AND 4;
+SELECT gen_random_uuid() AS run_id, gen_random_uuid() AS draft_id \gset
+-- A synthetic content hash: the sample has no raw artifact of its own (no DATA-23 lineage; RGW-5 evidence).
+INSERT INTO comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id, parser_version,
+       canonical_schema_version, registry_hash, status, failure_reason, unit_count, source_published,
+       source_effective, edition_note, processed_at)
+SELECT :'run_id'::uuid, s.source_id, 'rgw5-sample',
+       'sha256:' || encode(sha256(convert_to(:'run_id', 'UTF8')), 'hex'), s.parser_id, s.parser_version,
+       s.canonical_schema_version, s.registry_hash, 'SUCCEEDED', NULL, :units, s.source_published,
+       s.source_effective, s.edition_note, now()
+  FROM sample_source s;
+INSERT INTO comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
+SELECT :'run_id'::uuid, u.locator, CASE WHEN u.locator = :'root' THEN NULL ELSE u.parent_locator END, u.ordinal,
+       u.kind, u.body
+  FROM sample_unit u;
+INSERT INTO comply.catalog_draft (draft_id, run_id, state, version, created_at)
+VALUES (:'draft_id'::uuid, :'run_id'::uuid, 'DRAFT_PARSED', 0, now());
+COMMIT;
+SELECT 'sample|' || :'draft_id' || '|DRAFT_PARSED|' || :units || '|' || :routed;
+SQL
+    ;;
+  ai-usage)
+    require COMPLY_MIGRATOR_PASSWORD
+    if ! printf '%s\n' "$arg" | grep -Eqx "$UUID_RE"; then
+      echo "db-bootstrap: ai-usage needs a draft id argument" >&2
+      exit 2
+    fi
+    sql_as comply_migrator COMPLY_MIGRATOR_PASSWORD -v draft="$arg" <<'SQL'
+SET default_transaction_read_only = on;
+SELECT 'draft|' || d.draft_id || '|' || d.state FROM comply.catalog_draft d WHERE d.draft_id = :'draft'::uuid;
+SELECT 'run|' || a.agent_run_id || '|' || a.state || '|' || coalesce(a.reason, '-') || '|' || a.iterations || '|'
+       || coalesce(a.budget_outcome, '-') || '|'
+       || coalesce(extract(epoch FROM a.ended_at - a.started_at)::bigint::text, '-')
+  FROM comply.agent_run a WHERE a.draft_id = :'draft'::uuid ORDER BY a.started_at;
+SELECT 'usage|' || i.model_id || '|' || i.stage || '|' || count(*) || '|' || sum(i.input_tokens) || '|'
+       || sum(i.output_tokens) || '|' || sum(i.cost_micros) || '|' || max(i.latency_ms)
+  FROM comply.inference_run i JOIN comply.agent_run a ON a.agent_run_id = i.agent_run_id
+ WHERE a.draft_id = :'draft'::uuid
+ GROUP BY i.model_id, i.stage ORDER BY i.model_id, i.stage;
+SELECT 'total|' || count(i.*) || '|' || coalesce(sum(i.input_tokens), 0) || '|'
+       || coalesce(sum(i.output_tokens), 0) || '|' || coalesce(sum(i.cost_micros), 0)
+  FROM comply.agent_run a LEFT JOIN comply.inference_run i ON i.agent_run_id = a.agent_run_id
+ WHERE a.draft_id = :'draft'::uuid;
+SELECT 'proposals|' || p.status || '|' || count(*)
+  FROM comply.rule_proposal p WHERE p.draft_id = :'draft'::uuid GROUP BY p.status ORDER BY p.status;
+SQL
+    ;;
   *)
-    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts or counts)" >&2
+    echo "db-bootstrap: unknown step (expected pre-v1, post-v1, tenants, drafts, counts, sample-draft or ai-usage)" >&2
     exit 2
     ;;
 esac
```

- [ ] **Step 4: Run them to see them pass**

Run the narrow integration test command again, then `sh -n infra/terraform/modules/comply-stack/db-bootstrap.sh`.
Expected: 5 tests, 0 failures; `sh -n` prints nothing.

- [ ] **Step 5: Commit**

```bash
git add infra/terraform/modules/comply-stack/db-bootstrap.sh
git add platform/comply-adapters/src/test/java/io/github/mjh5153/comply/adapters/jdbc/DatabaseBootstrapIT.java
git commit -m "Add the dev sample-draft and read-only ai-usage steps to the bootstrap job"
```

### Task 5: The ops/rgw5 scripts

**Files:**
- Create:
  - `ops/rgw5/web_check.py`, `ops/rgw5/ai_run.py`, `ops/rgw5/cost_table.py`;
  - `ops/rgw5/README.md`.
- Test: `ops/rgw5/test_rgw5.py`

**Interfaces:**
- Consumes: from `ops/p5b/common.py` (unchanged): `load_config(path)` (refuses a file readable by others), `sign_in(cfg, user) -> token`, `http(method, url, body, headers, timeout=…) -> (status, json, seconds)` and `write_result(cfg, name, result)`.
- Produces:
  - `web_check.fetch`, `page_checks`, `config_checks` and `preflight_checks`, each returning a dict from check name to bool;
  - `ai_run.summarize(draft, status, body, elapsed) -> dict`;
  - `cost_table.parse(text) -> dict` and `cost_table.table(usage) -> str`.

- [ ] **Step 1: Write the failing tests**

Create `ops/rgw5/test_rgw5.py`:

```python
# implements: RGW-OPS-01, RGW-TF-01 (RGW-5 tooling; offline tests only, nothing leaves 127.0.0.1)
import http.server
import json
import os
import stat
import tempfile
import threading
import unittest
from unittest import mock

import ai_run
import cost_table
import web_check

API = "https://comply-api-123.europe-west1.run.app"
WEB = "https://comply-web-123.europe-west1.run.app"
CSP = ("default-src 'self'; style-src 'self' 'nonce-abc'; connect-src 'self' " + API
       + " https://identitytoolkit.googleapis.com https://securetoken.googleapis.com; frame-ancestors 'none'; "
         "base-uri 'self'; form-action 'self'; object-src 'none'")
PAGE = {"content-security-policy": CSP, "x-content-type-options": "nosniff", "referrer-policy": "no-referrer",
        "cache-control": "no-cache"}
USAGE = """2026-12-08 10:00:01 draft|d-1|DRAFT_AI_PROPOSED
run|r-1|STAGED|-|1|WITHIN|42
usage|model-x|CHANGE_IMPACT|1|1000|200|900|1500
usage|model-x|RULE_PROPOSAL|1|3000|800|2900|1500
usage|model-x|VERIFIER|1|2000|100|850|1500
total|3|6000|1100|4650
proposals|AI_PROPOSED|1
"""


class Rgw5Test(unittest.TestCase):
    def test_a_run_passes_only_when_staged_with_proposals(self):
        ok = ai_run.summarize("d-1", 200, {"runId": "r-1", "state": "STAGED", "reason": None,
                                           "proposalIds": ["p-1", "p-2"]}, 41.26)
        self.assertEqual(ok["proposalCount"], 2)
        self.assertEqual(ok["elapsedSeconds"], 41.3)
        self.assertTrue(ok["pass"])
        failed = ai_run.summarize("d-1", 200, {"runId": "r-1", "state": "FAILED_CLOSED", "reason": "BUDGET_TIME",
                                               "proposalIds": []}, 120.0)
        self.assertEqual(failed["reason"], "BUDGET_TIME")
        self.assertFalse(failed["pass"])
        self.assertFalse(ai_run.summarize("d-1", 200, {"state": "STAGED", "proposalIds": []}, 1.0)["pass"])
        disabled = ai_run.summarize("d-1", 404, {"code": "FEATURE_DISABLED"}, 0.2)
        self.assertEqual(disabled["code"], "FEATURE_DISABLED")
        self.assertFalse(disabled["pass"])
        self.assertFalse(ai_run.summarize("d-1", 0, None, 300.0)["pass"])

    def test_the_run_refuses_a_draft_id_that_is_not_a_uuid_before_reading_the_config(self):
        with mock.patch.object(ai_run.common, "load_config") as load:
            for argv in (["ai_run.py", "c.json"], ["ai_run.py", "c.json", "../x"],
                         ["ai_run.py", "c.json", "D0C0FFEE-0000-0000-0000-000000000000"]):
                with self.assertRaises(SystemExit):
                    ai_run.main(argv)
            load.assert_not_called()

    def test_the_run_calls_the_endpoint_once_with_no_body_and_a_long_timeout(self):
        draft = "0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a"
        with tempfile.TemporaryDirectory() as results:
            cfg = {"api": API + "/", "results": results}
            with mock.patch.object(ai_run.common, "load_config", return_value=cfg), \
                    mock.patch.object(ai_run.common, "sign_in", return_value="tok") as sign_in, \
                    mock.patch.object(ai_run.common, "http",
                                      return_value=(200, {"runId": "r", "state": "STAGED", "reason": None,
                                                          "proposalIds": ["p"]}, 3.0)) as http:
                self.assertEqual(ai_run.main(["ai_run.py", "c.json", draft]), 0)
            sign_in.assert_called_once_with(cfg, "operator-reviewer")
            http.assert_called_once_with("POST", API + "/v1/admin/catalog-drafts/" + draft + "/ai-proposals", None,
                                         {"Authorization": "Bearer tok"}, timeout=300)
            written = os.listdir(results)
            self.assertEqual(len(written), 1)
            with open(os.path.join(results, written[0]), encoding="utf-8") as f:
                self.assertNotIn("tok", f.read())

    def test_page_checks_require_the_exact_connect_src_and_the_security_headers(self):
        self.assertTrue(all(web_check.page_checks("root", 200, PAGE, API).values()))
        recaptcha = dict(PAGE, **{"content-security-policy": CSP.replace(
            "securetoken.googleapis.com;", "securetoken.googleapis.com https://www.google.com;")})
        self.assertFalse(web_check.page_checks("root", 200, recaptcha, API)["root.connectSrc"])
        other_api = web_check.page_checks("root", 200, PAGE, "https://elsewhere.run.app")
        self.assertFalse(other_api["root.connectSrc"])
        inline = dict(PAGE, **{"content-security-policy": CSP + "; script-src 'self' 'unsafe-inline'"})
        self.assertFalse(web_check.page_checks("root", 200, inline, API)["root.noUnsafeInline"])
        bare = web_check.page_checks("root", 200, {}, API)
        self.assertEqual(sorted(k for k, ok in bare.items() if ok), ["root.status"])

    def test_config_checks_compare_the_key_without_returning_it(self):
        config = {"apiOrigin": API, "firebaseApiKey": "k-123", "operatorTenantId": "operators-1"}
        checks = web_check.config_checks(200, {"cache-control": "no-store"}, config, API, "operators-1", "k-123")
        self.assertTrue(all(checks.values()))
        self.assertNotIn("k-123", json.dumps(checks))
        wrong = web_check.config_checks(200, {"cache-control": "no-cache"}, dict(config, firebaseApiKey="k-9"), API,
                                        "operators-1", "k-123")
        self.assertEqual(sorted(k for k, ok in wrong.items() if not ok),
                         ["config.firebaseApiKeyMatches", "config.noStore"])
        self.assertFalse(all(web_check.config_checks(200, {}, None, API, "operators-1", "k-123").values()))

    def test_preflight_checks_allow_only_the_web_origin(self):
        allowed = {"access-control-allow-origin": WEB, "access-control-allow-methods": "GET,POST,PUT,DELETE"}
        self.assertTrue(all(web_check.preflight_checks("preflight", 200, allowed, WEB, True).values()))
        self.assertFalse(web_check.preflight_checks("preflight", 200, {"access-control-allow-origin": "*"}, WEB,
                                                    True)["preflight.allowOrigin"])
        self.assertTrue(web_check.preflight_checks("otherOrigin", 403, {}, "https://x", False)["otherOrigin.notAllowed"])
        self.assertFalse(web_check.preflight_checks("otherOrigin", 200, {"access-control-allow-origin": "https://x"},
                                                    "https://x", False)["otherOrigin.notAllowed"])

    def test_fetch_returns_status_headers_and_body_from_a_local_server(self):
        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(418)
                self.send_header("X-Content-Type-Options", "nosniff")
                self.end_headers()
                self.wfile.write(b"teapot")

            def log_message(self, *args):
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            status, headers, body = web_check.fetch("GET", "http://127.0.0.1:%d/" % server.server_port)
        finally:
            server.shutdown()
            server.server_close()
        self.assertEqual((status, headers["x-content-type-options"], body), (418, "nosniff", b"teapot"))

    def test_the_cost_table_reads_the_job_lines_and_sums_in_dollars(self):
        text = cost_table.table(cost_table.parse(USAGE))
        self.assertIn("Draft `d-1`, now `DRAFT_AI_PROPOSED`.", text)
        self.assertIn("Run `r-1`: `STAGED`, reason `-`, 1 iteration(s), budget `WITHIN`, 42 s.", text)
        self.assertIn("Proposals: 1 AI_PROPOSED.", text)
        self.assertIn("| Output tokens (with thinking) |", text)
        self.assertIn("| model-x | RULE_PROPOSAL | 1 | 3000 | 800 | $0.002900 | 1500 ms |", text)
        self.assertIn("| **Total** | | 3 | 6000 | 1100 | $0.004650 | |", text)
        with self.assertRaises(ValueError):
            cost_table.parse(USAGE.replace("total|3|6000|1100|4650", "total|3|6000"))
        with self.assertRaises(ValueError):
            cost_table.parse("run|r-1|STAGED|-|1|WITHIN|42\n")

    def test_config_must_still_be_private(self):
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
            json.dump({"api": API, "web": WEB}, f)
        try:
            os.chmod(f.name, 0o640)
            with self.assertRaises(SystemExit):
                web_check.main(["web_check.py", f.name])
            os.chmod(f.name, stat.S_IRUSR | stat.S_IWUSR)
            self.assertEqual(web_check.common.load_config(f.name)["web"], WEB)
        finally:
            os.unlink(f.name)


if __name__ == "__main__":
    unittest.main()
```

- [ ] **Step 2: Run them to see them fail**

Run: `python3 -I -B -m unittest discover -s ops/rgw5 -p 'test_*.py'`
Expected: ERROR, `ModuleNotFoundError: No module named 'ai_run'`.

- [ ] **Step 3: Write the scripts**

Create `ops/rgw5/web_check.py`:

```python
# implements: RGW-TF-01, RGW-WEB-03 (RGW-5 tooling)
"""Checks the deployed comply-web and the API's CORS answer to it, without signing in.

Usage:
  python3 -I ops/rgw5/web_check.py <config.json>

Reads "web" (the comply-web origin), "api", "webApiKey" and users.operator-reviewer.tenantId from the config. Checks:
  - the page and a deep link answer 200 with the CSP, nosniff, no-referrer and no-cache headers;
  - /config.json names the API origin and the operators' tenant, and carries the config's web API key (compared, never
    printed), with Cache-Control no-store;
  - the API's preflight from the web origin allows it, and a preflight from another origin is not allowed.
"""
import json
import os
import sys
import urllib.error
import urllib.request

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "p5b"))
import common  # noqa: E402

OTHER_ORIGIN = "https://not-comply.example"
CONNECT_HOSTS = ("https://identitytoolkit.googleapis.com", "https://securetoken.googleapis.com")


def fetch(method, url, headers=None, timeout=30):
    """Returns (status, lower-case header dict, body bytes); status 0 and no body on a network error."""
    request = urllib.request.Request(url, method=method)
    for k, v in (headers or {}).items():
        request.add_header(k, v)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, {k.lower(): v for k, v in response.headers.items()}, response.read()
    except urllib.error.HTTPError as e:
        return e.code, {k.lower(): v for k, v in e.headers.items()}, e.read()
    except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as e:
        print("network error:", type(e).__name__, file=sys.stderr)
        return 0, {}, b""


def page_checks(name, status, headers, api):
    csp = headers.get("content-security-policy", "")
    directives = {d.strip().split(" ")[0]: d.strip().split(" ")[1:] for d in csp.split(";") if d.strip()}
    connect = directives.get("connect-src", [])
    return {
        name + ".status": status == 200,
        name + ".connectSrc": connect == ["'self'", api] + list(CONNECT_HOSTS),
        name + ".frameAncestors": directives.get("frame-ancestors") == ["'none'"],
        name + ".noUnsafeInline": bool(csp) and "'unsafe-inline'" not in csp and "'unsafe-eval'" not in csp,
        name + ".nosniff": headers.get("x-content-type-options") == "nosniff",
        name + ".noReferrer": headers.get("referrer-policy") == "no-referrer",
        name + ".noCache": headers.get("cache-control") == "no-cache",
    }


def config_checks(status, headers, config, api, tenant, key):
    config = config if isinstance(config, dict) else {}
    return {
        "config.status": status == 200,
        "config.noStore": headers.get("cache-control") == "no-store",
        "config.apiOrigin": config.get("apiOrigin") == api,
        "config.operatorTenantId": config.get("operatorTenantId") == tenant,
        "config.firebaseApiKeyMatches": config.get("firebaseApiKey") == key,
    }


def preflight_checks(name, status, headers, origin, allowed):
    allow = headers.get("access-control-allow-origin")
    if allowed:
        methods = [m.strip() for m in headers.get("access-control-allow-methods", "").split(",")]
        return {
            name + ".status": status in (200, 204),
            name + ".allowOrigin": allow == origin,
            name + ".allowsGet": "GET" in methods,
        }
    return {name + ".notAllowed": allow is None and status in (200, 204, 403)}


def main(argv):
    if len(argv) != 2:
        sys.exit(__doc__)
    cfg = common.load_config(argv[1])
    web, api = cfg["web"].rstrip("/"), cfg["api"].rstrip("/")
    tenant = cfg["users"]["operator-reviewer"]["tenantId"]
    checks = {}
    for name, path in (("root", "/"), ("deepLink", "/drafts")):
        status, headers, _ = fetch("GET", web + path)
        checks.update(page_checks(name, status, headers, api))
    status, headers, body = fetch("GET", web + "/config.json")
    try:
        config = json.loads(body) if body else None
    except ValueError:
        config = None
    checks.update(config_checks(status, headers, config, api, tenant, cfg["webApiKey"]))
    request = {"Access-Control-Request-Method": "GET", "Access-Control-Request-Headers": "authorization"}
    for name, origin, allowed in (("preflight", web, True), ("otherOrigin", OTHER_ORIGIN, False)):
        status, headers, _ = fetch("OPTIONS", api + "/v1/me", dict(request, Origin=origin))
        checks.update(preflight_checks(name, status, headers, origin, allowed))
    failed = sorted(k for k, ok in checks.items() if not ok)
    result = {"web": web, "checks": checks, "failed": failed, "pass": not failed}
    print("checks=%d failed=%s pass=%s" % (len(checks), ",".join(failed) or "-", result["pass"]))
    common.write_result(cfg, "web-check", result)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
```

Create `ops/rgw5/ai_run.py`:

```python
# implements: RGW-OPS-01 (RGW-5 tooling)
"""Starts the one approved AI run on one dev draft and records what the API answered.

Usage:
  python3 -I ops/rgw5/ai_run.py <config.json> <draftId>

Signs in as operator-reviewer (a catalog reviewer) and calls POST /v1/admin/catalog-drafts/<draftId>/ai-proposals once,
with no body. The call is synchronous, so it waits up to 300 s. It never retries: a second call would be a second run.
Prints and records the status, the run's state and reason, how many proposals were staged and the elapsed time; never a
token, key or password.
"""
import os
import re
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "p5b"))
import common  # noqa: E402

UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
TIMEOUT_SECONDS = 300


def summarize(draft, status, body, elapsed):
    """The record of one run. It passes only when the API answered 200 with state STAGED and at least one proposal."""
    body = body if isinstance(body, dict) else {}
    proposals = body.get("proposalIds") if isinstance(body.get("proposalIds"), list) else []
    state = body.get("state")
    return {
        "draftId": draft,
        "status": status,
        "runId": body.get("runId"),
        "state": state,
        "reason": body.get("reason"),
        "code": body.get("code"),
        "proposalCount": len(proposals),
        "proposalIds": proposals,
        "elapsedSeconds": round(elapsed, 1),
        "pass": status == 200 and state == "STAGED" and len(proposals) > 0,
    }


def main(argv):
    if len(argv) != 3 or not UUID.match(argv[2]):
        sys.exit(__doc__)
    cfg = common.load_config(argv[1])
    draft = argv[2]
    token = common.sign_in(cfg, "operator-reviewer")
    url = "%s/v1/admin/catalog-drafts/%s/ai-proposals" % (cfg["api"].rstrip("/"), draft)
    status, body, elapsed = common.http("POST", url, None, {"Authorization": "Bearer " + token},
                                        timeout=TIMEOUT_SECONDS)
    result = summarize(draft, status, body, elapsed)
    print("status=%d state=%s reason=%s proposals=%d elapsed=%.1fs pass=%s" % (
        status, result["state"], result["reason"], result["proposalCount"], elapsed, result["pass"]))
    common.write_result(cfg, "ai-run", result)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
```

Create `ops/rgw5/cost_table.py`:

```python
# implements: RGW-OPS-01 (RGW-5 tooling)
"""Turns the comply-db-bootstrap job's ai-usage lines into the evidence's cost table.

Usage:
  <ai-usage lines on stdin> | python3 -I ops/rgw5/cost_table.py

Reads the lines the job wrote to its log (draft|, run|, usage|, total|, proposals|) and prints a Markdown table: one row
per model and stage with calls, tokens (output tokens include thinking tokens, as the API records them), recorded cost
in US dollars and the slowest call, then the total. The cost is
what the API recorded from the configured rates, not the bill; the evidence sets the two side by side.
"""
import sys

KINDS = {"draft": 3, "run": 7, "usage": 8, "total": 5, "proposals": 3}


def parse(text):
    """The ai-usage lines by kind. A line's last space-separated word is read, so a log prefix (a timestamp) does
    not matter; other lines are skipped. An ai-usage line with the wrong number of fields is an error."""
    out = {k: [] for k in KINDS}
    for line in text.splitlines():
        words = line.split()
        fields = words[-1].split("|") if words else [""]
        if fields[0] not in KINDS:
            continue
        if len(fields) != KINDS[fields[0]]:
            raise ValueError("malformed %s line: %d fields" % (fields[0], len(fields)))
        out[fields[0]].append(fields[1:])
    if len(out["draft"]) != 1 or len(out["total"]) != 1:
        raise ValueError("expected one draft line and one total line")
    return out


def dollars(micros):
    return "$%.6f" % (int(micros) / 1_000_000)


def table(usage):
    rows = ["| Model | Stage | Calls | Input tokens | Output tokens (with thinking) | Recorded cost | Slowest call |",
            "|---|---|---:|---:|---:|---:|---:|"]
    for model, stage, calls, tokens_in, tokens_out, cost, latency in usage["usage"]:
        rows.append("| %s | %s | %s | %s | %s | %s | %s ms |" % (
            model, stage, calls, tokens_in, tokens_out, dollars(cost), latency))
    calls, tokens_in, tokens_out, cost = usage["total"][0]
    rows.append("| **Total** | | %s | %s | %s | %s | |" % (calls, tokens_in, tokens_out, dollars(cost)))
    draft_id, state = usage["draft"][0]
    lines = ["Draft `%s`, now `%s`." % (draft_id, state), ""]
    for run_id, run_state, reason, iterations, budget, seconds in usage["run"]:
        lines.append("Run `%s`: `%s`, reason `%s`, %s iteration(s), budget `%s`, %s s." % (
            run_id, run_state, reason, iterations, budget, seconds))
    lines.append("Proposals: " + (", ".join("%s %s" % (count, status) for status, count in usage["proposals"])
                                  or "none") + ".")
    return "\n".join(lines + [""] + rows)


if __name__ == "__main__":
    print(table(parse(sys.stdin.read())))
```

Create `ops/rgw5/README.md`:

~~~~markdown
# RGW-5 dev checks

Scripts for the RGW-5 dev steps (plan `docs/superpowers/plans/2026-12-07-rgw-5-hosting-and-dev-journey.md`). Each
one runs only inside a step a human has approved. They use the standard library and the P5b helpers in
`ops/p5b/common.py`, and read the same private config file (mode 0600, kept in the scratchpad, never committed), with
one more key: `"web"`, the comply-web origin from `terraform output web_uri`.

| Script | Step | What it does |
|---|---|---|
| `web_check.py <config>` | after Apply 1 | Checks comply-web's headers, `/config.json` and the API's CORS answer, without signing in. |
| `ai_run.py <config> <draftId>` | after Apply 2 | Starts the one AI run on the sample draft as `operator-reviewer`. Never retries. |
| `cost_table.py` | after the UI journey | Reads the bootstrap job's `ai-usage` lines on stdin and prints the evidence's cost table. |

Results go to the config's `results` directory as JSON. No script prints or records a token, password or key: the
web API key is compared, and only whether it matched is kept.

Offline tests (no network beyond 127.0.0.1):

```sh
python3 -I -B -m unittest discover -s ops/rgw5 -p 'test_*.py'
```
~~~~

- [ ] **Step 4: Run them to see them pass**

Run both ops test commands from Build commands.
Expected: `Ran 9 tests … OK` for `ops/rgw5` and for `ops/p5b`. No `__pycache__` is written (`-B`).

- [ ] **Step 5: Commit**

```bash
git add ops/rgw5/web_check.py
git add ops/rgw5/ai_run.py
git add ops/rgw5/cost_table.py
git add ops/rgw5/test_rgw5.py
git add ops/rgw5/README.md
git commit -m "Add offline-tested scripts for the RGW-5 web check, the one AI run and its cost table"
```

### Task 6: The runbooks

**Files:**
- Modify: `docs/runbooks/agent-proposals.md`, `docs/runbooks/operations.md`

**Interfaces:**
- Consumes: the Task 3 variable names, the Task 4 step names, the Task 5 script names.
- Produces: the operator steps Task 8 follows.

- [ ] **Step 1: Correct the agent-proposals runbook**

The cost settings come from the environment, Terraform now holds the IAM binding, and thinking tokens are counted (the old note said they were not):

```diff
diff --git a/docs/runbooks/agent-proposals.md b/docs/runbooks/agent-proposals.md
--- a/docs/runbooks/agent-proposals.md
+++ b/docs/runbooks/agent-proposals.md
@@ -28,20 +28,26 @@
 | `COMPLY_AI_VERTEX_MODEL_ID` | The model id the run records on every inference. |
 
 These are configuration, not secrets. The per-call timeout is `comply.ai.vertex.timeout` (`PT30S`).
-The cost model is `comply.ai.cost.input-micros-per-1k: 300` and `comply.ai.cost.output-micros-per-1k: 2500`;
-a call costs `(inputTokens x 300 + outputTokens x 2500) / 1000` micro-dollars, using integer division.
+The cost model is `comply.ai.cost.input-micros-per-1k` and `comply.ai.cost.output-micros-per-1k`, from
+`COMPLY_AI_COST_INPUT_MICROS_PER_1K` and `COMPLY_AI_COST_OUTPUT_MICROS_PER_1K` (defaults 300 and 2500). Set them to
+the model's list price per 1,000 tokens, in micro-dollars. A call costs
+`(inputTokens x input + outputTokens x output) / 1000` micro-dollars, using integer division. This is the recorded
+cost the budgets use; the bill is what Google charges.
 
-The runtime service account needs Vertex AI user access. That IAM binding and its Terraform are not part of
-Phase 3b and need approval before any deployment. Nothing in this phase provisions them.
+On Cloud Run, Terraform sets all of these from `modules/comply-stack` (RGW-5): the flag from `ai_proposals_enabled`,
+the project from `project_id`, the location from `region`, the model from `ai_model_id` and the rates from
+`ai_cost_input_micros_per_1k` and `ai_cost_output_micros_per_1k`. Only dev wires them; prod never sets them. While the
+flag is on, and only then, the API's service account holds `roles/aiplatform.user`; Terraform refuses the flag without
+a model ID. Each change to these settings is its own approved apply.
 
 With the project **or** the location blank, a model gateway that fails every call is wired, so every run ends
 `FAILED_CLOSED` with reason `MODEL_ERROR`. This is the safe state when the flag is on but Vertex is not configured.
 A project or location that is set but malformed (the location must match `[a-z0-9-]{1,64}`, the project a plain path
 segment) is different: it fails application startup, even with the flag off. Leave both blank or set both correctly.
 
-Before first enabling, confirm the model and its budget: the gateway counts output tokens from the response's
-candidate token count only, so a model that spends thinking tokens is under-counted against the token and cost
-budgets.
+Before first enabling, confirm the model, its location and its budget. The gateway reads `promptTokenCount`,
+`candidatesTokenCount` and `thoughtsTokenCount`; thinking tokens count as output against the token and cost budgets
+(DEC-THINKING-TOKENS).
 
 ## Endpoints
 
```

- [ ] **Step 2: Add the RGW-5 dev steps to the operations runbook**

```diff
diff --git a/docs/runbooks/operations.md b/docs/runbooks/operations.md
--- a/docs/runbooks/operations.md
+++ b/docs/runbooks/operations.md
@@ -362,6 +362,59 @@
 **Residual risk.** If an `ALTER ROLE ... PASSWORD` in the bootstrap fails, the server may log the failing statement.
 Check the Cloud SQL logs after each bootstrap run, and rotate any password that appears.
 
+## RGW-5: comply-web and the dev AI run
+
+This is the order for the RGW-5 dev steps (plan `2026-12-07-rgw-5-hosting-and-dev-journey.md`, Task 8). Each step
+is its own human approval; stop on any failure. The shell settings, the bootstrap job rules and "secrets never pass
+through a file" from "First deployment" apply. Prod is never planned or applied.
+
+The comply-web origin is Cloud Run's deterministic URL, `https://comply-web-<project number>.us-central1.run.app`.
+It is the only origin the API allows, and `terraform output web_uri` prints it. The service's older hashed URL also
+serves the pages, but sign-in from it fails CORS: give operators only the `web_uri` link.
+
+1. **Images.** From this worktree at the commit under test (`<sha>`):
+   - API: `./platform/mvnw -B -f platform/pom.xml -pl comply-api -am -DskipTests install`, then
+     `./platform/mvnw -B -f platform/pom.xml -pl comply-api -DskipTests spring-boot:build-image -Dspring-boot.build-image.classifier=exec -Dspring-boot.build-image.imageName=$REGISTRY/comply-api:<sha>`
+   - Web: `docker build --platform=linux/amd64 -t $REGISTRY/comply-web:<sha> web`
+   - `docker push` each, then `docker inspect --format='{{index .RepoDigests 0}}' <image>` for its digest. The
+     scan worker and ingestion keep the digests already in `$VARS`.
+2. **Apply 1: comply-web.** In `$VARS`, set `api_image` and `web_image` to the new digests and
+   `operator_idp_tenant_id` to the operators' Identity Platform tenant ID. The browser API key is public in every
+   page, but it stays out of files: `export TF_VAR_firebase_api_key="$(python3 -I -c 'import json,sys; print(json.load(open(sys.argv[1]))["webApiKey"])' <config>)"`.
+   Leave `ai_proposals_enabled` false. Then
+   `terraform -chdir=infra/terraform/env/dev plan -var-file=$VARS -out=rgw5-web.tfplan`. Expect only: the
+   `comply-web` service account and its `serviceAccountUser` grant to the deploy identity, the `aiplatform` service,
+   the `comply-web` service, a new API revision (image, `COMPLY_WEB_ORIGINS`, the `COMPLY_AI_*` settings with the
+   flag false) and the bootstrap job (its script and `COMPLY_ALLOW_SAMPLE_DRAFT=true`). Any destroy or replace needs
+   its own yes. Read, approve, `terraform -chdir=infra/terraform/env/dev apply rgw5-web.tfplan`. The API applies the
+   new migration at startup.
+3. **Sample draft.** Pick a HIPAA locator whose subtree holds 1 to 4 `REQUIREMENT` or `APPLICABILITY` units, then
+   `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=sample-draft,<locator> --wait`.
+   The job's log line `sample|<draftId>|DRAFT_PARSED|<units>|<routed>` names the draft. The draft is permanent: it is
+   a dev record with a synthetic content hash and no raw artifact of its own.
+4. **Sign-in from comply-web.** In Identity Platform, add the comply-web host (`comply-web-<project number>.us-central1.run.app`)
+   to the authorized domains. On the browser API key, allow the Token Service API beside the Identity Toolkit API
+   (the SDK refreshes the ID token through `securetoken.googleapis.com`). Add `"web": "<web_uri>"` to the P5b
+   config, then `python3 -I ops/rgw5/web_check.py <config>`. Sign in once as each operator. If sign-in needs
+   reCAPTCHA (a CSP violation for `www.google.com` or `www.gstatic.com` in the browser console), stop: the CSP change
+   needs its own decision.
+5. **Apply 2: AI on.** Set `ai_proposals_enabled = true`, `ai_model_id` and the two rates (the human's choice, from
+   the model's list price) in `$VARS`; plan to `rgw5-ai-on.tfplan`. Expect only the API's Vertex AI grant and a new
+   API revision. Read, approve, apply.
+6. **The AI run.** `python3 -I ops/rgw5/ai_run.py <config> <draftId>`, once. It waits up to 300 s. If it does not
+   end `STAGED` with proposals, stop and ask; never run it again without a new approval.
+7. **The review, through the UI.** At `web_uri`, `operator-reviewer` opens the draft, reads the source of each
+   proposal, accepts or rejects every one, validates and approves the draft. `operator-publisher` then publishes it.
+   Neither uses the API directly. Note each screen's result for the evidence.
+8. **Usage and cost.** `gcloud run jobs execute comply-db-bootstrap --region=$REGION --project=$PROJECT --args=ai-usage,<draftId> --wait`,
+   save the execution's log as in the restore drill (`gcloud logging read ... > <scratchpad>/ai-usage.txt`), then
+   `python3 -I ops/rgw5/cost_table.py < <scratchpad>/ai-usage.txt`. Set the billing report's Vertex AI cost for the
+   day beside it once it appears (it lags by up to a day).
+9. **Apply 3: AI off.** Set `ai_proposals_enabled = false` and `ai_model_id = ""` in `$VARS`; plan to
+   `rgw5-ai-off.tfplan`. Expect the grant removed and a new API revision. Read, approve, apply.
+10. **Read back.** Run `web_check.py` again. `POST /v1/admin/catalog-drafts/<draftId>/ai-proposals` as
+    `operator-reviewer` now answers 404 `FEATURE_DISABLED`. A plan with the same `$VARS` shows no changes.
+
 ## What P5b still owes
 
 These need a deployed stack, so P5a could only prepare them:
```

- [ ] **Step 3: Check the names**

Run: `grep -n "ai_proposals_enabled\|ai_model_id\|ai_cost_input_micros_per_1k\|allow_sample_draft\|web_uri" infra/terraform/modules/comply-stack/main.tf infra/terraform/env/dev/main.tf docs/runbooks/agent-proposals.md docs/runbooks/operations.md`
Expected: every name the runbooks use is defined in the Terraform files.

- [ ] **Step 4: Commit**

```bash
git add docs/runbooks/agent-proposals.md
git add docs/runbooks/operations.md
git commit -m "Document the dev AI settings and the RGW-5 dev steps in the runbooks"
```

### Task 7: Local checks, security and accessibility passes, and the local evidence

**Files:**
- Create: `docs/superpowers/evidence/RGW-5-gate.md` (sections 1 to 8; the dev sections say "pending")

**Interfaces:**
- Consumes: the commits and reports of Tasks 1 to 6.
- Produces: the evidence file Task 8 and Task 9 extend.

- [ ] **Step 1: Run every local check**

Run, in order (npm, Docker and Maven with the sandbox off):
1. `npm --prefix web ci`
2. `npm --prefix web run api:check`
3. `npm --prefix web run lint`
4. `npm --prefix web run lint:rules`
5. `npm --prefix web test`
6. `npm --prefix web run build`
7. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e:image`
8. `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock npm --prefix web run e2e`
9. the two ops test commands;
10. the offline Terraform validation;
11. the Java normal build.

Expected:
- 1 to 10 pass: 97 unit tests, 18 Playwright tests, 9 and 9 ops tests, valid Terraform.
- 11 is BUILD SUCCESS: RGW-TF-01 and RGW-OPS-01 are reported "pending" (their phase is not yet due).

Record each result line.

- [ ] **Step 2: Security pass**

Record each item's result:
- **Untrusted text:** `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing; the heading's locator is interpolated.
- **Storage:** `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment in `firebase-identity-client.ts`, as at RGW-4.
- **Reload:** the notice reloads only on the operator's click, and never for any error other than a stale module.
- **CSP:** `git diff 42a0f9d -- web/nginx` is empty. `web_check.py` will check the served CSP on dev.
- **comply-web account:** `InfraPolicyTest` `RGWTF01_comply_webRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin` passes. `grep -n "secret" infra/terraform/modules/cloudrun-web/main.tf` prints nothing.
- **CORS:** `COMPLY_WEB_ORIGINS` is the one derived origin; `web_check.py` will check a foreign origin is refused.
- **AI grant:** `RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn` passes; prod passes no AI variable (`grep -n "ai_" infra/terraform/env/prod/main.tf` prints nothing).
- **Bootstrap:** `sample-draft` refuses without the flag (exit 3) and refuses a bad locator (exit 2), both proven by the IT. `ai-usage` runs read only. Neither prints a password: the IT checks the output.
- **Scripts:** no token, password or key in any result file. Proven by `test_the_run_calls_the_endpoint_once_with_no_body_and_a_long_timeout` and `test_config_checks_compare_the_key_without_returning_it`.
- **Dependencies:** `git diff 42a0f9d -- web/package.json web/package-lock.json` is empty. Run `npm --prefix web audit --omit=dev` and record the total; it must equal RGW-4's.
- **Secrets:** export and scan the committed tree with gitleaks:
  - `mkdir -p /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-scan`
  - `git archive --format=tar -o /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-scan/tree.tar HEAD web infra ops docs/runbooks platform/comply-api/src/main/resources/application.yaml .gitleaks.toml`
  - `tar -xf /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-scan/tree.tar -C /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-scan`
  - `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock docker run --rm -v /private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/rgw5-scan:/repo -w /repo ghcr.io/gitleaks/gitleaks:v8.28.0 dir . --config /repo/.gitleaks.toml --redact --exit-code 1` (sandbox off)

  Expected: `no leaks found`. If anything is found, stop and report it by path:line. Never add an allowlist entry.

- [ ] **Step 3: Accessibility pass**

Record a table of item and result:
- **Notice:** `role="alert"`, its text and a real button; it does not take focus away from the operator.
- **Disabled controls:** Accept, Reject proposal, Validate, Approve, Publish and Reject draft… stay in the tab order with `aria-disabled`; both reject buttons point to their hint by `aria-describedby`.
- **Heading:** the focused `h1` names the unit.
- **Focus:** a failed first navigation no longer skips focus handling.
- **Drafts list:** caption and `scope` headers, now unit-tested.
- **Unchanged from RGW-4:** the axe journey was not changed. It is not run here because the journey API is not part of this plan's checks; say so.
- **Not covered:** a screen-reader run and a contrast check by hand. Say so.

- [ ] **Step 4: Write the local evidence**

Write `docs/superpowers/evidence/RGW-5-gate.md` with sections 1 to 8 of the list in Task 9. Sections 9 to 15 read "Pending: Task 8 / Task 9." It cites RGW-TF-01 and RGW-OPS-01 by ID.

- [ ] **Step 5: Commit, then stop before Task 8**

```bash
git add docs/superpowers/evidence/RGW-5-gate.md
git commit -m "Record the RGW-5 local checks and the security and accessibility passes"
```

Report the local results and stop. Task 8 begins only when the human approves its step 1.

### Task 8: The dev steps, each its own approval

**Files:**
- Modify: `docs/superpowers/evidence/RGW-5-gate.md` (sections 9 to 13, as each step ends)
- Scratch only, never committed:
  - the P5b config (`/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/p5b-config.json`, mode 0600);
  - the dev variables file the P5b deploy used (`/private/tmp/claude-501/-Users-mickeyjoelhess-projects-comply-api-blueprint/3c8e9512-fa6d-43e4-95e7-bfeaa2891f58/scratchpad/dev.tfvars`);
  - plan files, logs and results.

**Interfaces:**
- Consumes: everything above; `docs/runbooks/operations.md` "RGW-5: comply-web and the dev AI run" (Task 6) is the procedure.
- Produces: the dev evidence.

Each step below is a stop. Before it, Claude says in a few lines what the step does, what it changes, what it costs, and what is expected. It then runs the step only after the human answers with approval for that step. After it, Claude reports the result and stops again. A step that does not end as expected stops the task: report and wait. Commands are the runbook's; `$REGION` is `us-central1` and `$PROJECT` the dev project, written as literals.

- [ ] **Step 1 (approval): Build and push the two images.** Runbook step 1, at the Task 7 commit:
  - `gcloud auth configure-docker us-central1-docker.pkg.dev`, if not already done;
  - build both images;
  - `docker push` each;
  - read their digests.

  Record the commit and both digests.
- [ ] **Step 2 (approval): Plan Apply 1.** Update the dev variables file: `api_image` and `web_image` digests and `operator_idp_tenant_id`. Then, in one command, export `TF_VAR_firebase_api_key` from the config and run `terraform -chdir=infra/terraform/env/dev plan -var-file=<dev.tfvars> -out=<scratchpad>/rgw5-web.tfplan`.
  - Show the human the summary line and each resource address with its action.
  - Expected changes only:
    - the `web` service account;
    - its `serviceAccountUser` grant;
    - `aiplatform.googleapis.com`;
    - `comply-web`;
    - an in-place update of `comply-api` (image, `COMPLY_WEB_ORIGINS`, `COMPLY_AI_*` with the flag false);
    - an in-place update of `comply-db-bootstrap` (script, `COMPLY_ALLOW_SAMPLE_DRAFT`).
  - No destroy, no replace.
- [ ] **Step 3 (approval): Apply 1.** `terraform -chdir=infra/terraform/env/dev apply <scratchpad>/rgw5-web.tfplan`. Then:
  - `terraform -chdir=infra/terraform/env/dev output web_uri`: it must equal `https://comply-web-<project number>.us-central1.run.app`;
  - the API logs show V13 applied and the API ready;
  - `curl -fsS <api>/v1/health` or the P5b health check passes;
  - the scan worker and ingestion revisions are unchanged.
- [ ] **Step 4 (approval): Make the sample draft.** Choose a locator with the human:
  1. Run the `drafts` step to see the current HIPAA draft.
  2. Propose one `ecfr:45/164/...` section with 1 to 4 requirement units. One way to find one: read its units through the API's draft and proposal endpoints as `operator-reviewer`, or from the P5b ingestion evidence.
  3. Run `sample-draft <locator>` with `--args=sample-draft,<locator>`.
  4. Record the `sample|…` line and the draft ID.
- [ ] **Step 5 (human): Sign-in settings.** The human:
  - adds the comply-web host to the operator tenant's authorized domains;
  - allows the Token Service API on the browser API key (D13).

  Claude then adds `"web": "<web_uri>"` to the config and runs `python3 -I ops/rgw5/web_check.py <config>`. Expected: `failed=- pass=True`.
  The human then signs in at `web_uri` once as each operator and says what they saw. If sign-in fails or the browser console shows a CSP violation, stop (D13).
- [ ] **Step 6 (approval): Plan and apply Apply 2, AI on.**
  - The human gives the model ID and its two rates (D11). Set `ai_proposals_enabled = true`, `ai_model_id` and the rates in the dev variables file.
  - Plan to `rgw5-ai-on.tfplan`. Expected: the `api_uses_vertex_ai` grant created, and `comply-api` updated in place (the flag, the model and the rates). Nothing else.
  - Show the plan, wait for approval of the apply, apply.
- [ ] **Step 7 (approval): The one AI run.** `python3 -I ops/rgw5/ai_run.py <config> <draftId>`.
  - Expected: `status=200 state=STAGED … pass=True`, within 300 s.
  - Record the line and the result file's run ID and proposal count.
  - On anything else, stop. Do not run it again.
- [ ] **Step 8 (human): The review through the UI.** At `web_uri`:
  - `operator-reviewer` opens the draft, opens each proposal, shows its source text, and accepts or rejects it with a reason;
  - then validates the draft and approves it;
  - `operator-publisher` signs in and publishes it.

  After each of the four stages Claude reads the draft back with the `drafts` step or `ai-usage` and records the state. The stages are proposals decided, validated, approved and published. The human reports anything the UI got wrong; any such report is a finding for the evidence.
- [ ] **Step 9 (approval): Usage and cost.**
  - Run `ai-usage <draftId>`.
  - Save the execution's log lines to `<scratchpad>/ai-usage.txt` with the runbook's `gcloud logging read` command.
  - Run `python3 -I ops/rgw5/cost_table.py < <scratchpad>/ai-usage.txt`.
  - Put the table in the evidence. When the billing report shows the day's Vertex AI cost, the human or Claude adds it beside the table.
- [ ] **Step 10 (approval): Plan and apply Apply 3, AI off.**
  - Set `ai_proposals_enabled = false` and `ai_model_id = ""`. Plan to `rgw5-ai-off.tfplan`.
  - Expected: the grant destroyed, and `comply-api` updated in place. Show it, wait for approval, apply.
- [ ] **Step 11 (approval): Read back.**
  - `web_check.py` passes again.
  - As `operator-reviewer`, `POST …/ai-proposals` on the sample draft answers `404 FEATURE_DISABLED`. Use `common.http` from a one-off scratch script that prints only the status and code.
  - A new plan with the same variables shows `No changes.`
  - Record all three.
- [ ] **Step 12: Commit the dev evidence**

```bash
git add docs/superpowers/evidence/RGW-5-gate.md
git commit -m "Record the RGW-5 dev deploy, the one AI run and the two-operator review"
```

### Task 9: Register rows, the gate build and PROC-08

**Files:**
- Modify:
  - `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (section A.24, rows RGW-TF-01 and RGW-OPS-01);
  - `platform/README.md` (the `Rule Governance Workbench: deployment` row);
  - `docs/superpowers/evidence/RGW-5-gate.md`.

**Interfaces:**
- Consumes: Tasks 1 to 8.
- Produces: the evidence record for PROC-08.

- [ ] **Step 1: Mark the rows implemented**

In section A.24, change the status of `RGW-TF-01` and `RGW-OPS-01` from `PLANNED` to `IMPLEMENTED`. Nothing else changes.

In `platform/README.md`, replace:

```markdown
| Rule Governance Workbench: deployment | Planned | phase:RGW-5 | - |
```

with:

```markdown
| Rule Governance Workbench deployment: comply-web on Cloud Run, one web origin, dev AI run reviewed and published by two operators | Implemented | phase:RGW-5 | RGW-5-gate.md |
```

- [ ] **Step 2: Run the gate build, then fill in its section**

Check that no other Maven build is running, then run the Java gate command.
Expected: BUILD SUCCESS, with every row due at RGW-5 IMPLEMENTED and verified. Record the commit, finish time, total time and the summed unit and integration test counts.

**The evidence sections** (`docs/superpowers/evidence/RGW-5-gate.md`), as in `docs/superpowers/evidence/RGW-4-gate.md`:

1. **Commits:** a table of task, commit and subject.
2. **What is now verified locally:**
   - RGW-TF-01: the two `InfraPolicyTest` tests, by name, and the offline `validate` of dev and prod;
   - RGW-WEB-02 and RGW-UX-03 to RGW-UX-05: the new and changed web tests, by title;
   - the bootstrap steps: the two `DatabaseBootstrapIT` tests;
   - the scripts: the 9 ops tests.
3. **Gaps closed:** each RGW-4 "Still open" item tagged RGW-5 that closed, one line each, with its test.
4. **Gate B decisions applied:** D1 to D18, with the human's approval words.
5. **PROC-04: changed assertions:** the D17 list, verbatim, and any other change found in the task reports.
6. **Security pass:** the Task 7 results.
7. **Accessibility pass:** the Task 7 table.
8. **Local checks:** the Task 7 result lines, and the Task 2 bundle size.
9. **Dev deploy:**
   - the commit and image digests;
   - the three plans' change lists and apply results;
   - `web_uri`;
   - the `web_check.py` results (both runs);
   - the V13 migration line.
10. **The AI run and the review (RGW-OPS-01):**
    - the sample draft line and locator;
    - the `ai_run.py` line;
    - each proposal's decision, with reason where rejected;
    - the draft's state after each stage, read back;
    - who did each stage, by operator name;
    - what the human saw in the UI.
11. **Cost:**
    - the `cost_table.py` table;
    - the billing report's figure, or "not yet available" with the date;
    - comply-web's cost assumptions: scale to zero, 128 MiB, 1 CPU only during requests, at most 2 instances, no database connections, a few operator sessions a day;
    - the line that recorded cost is from the configured rates, not the bill.
12. **Read back:** the Task 8 step 11 results.
13. **Plan deviations (human decisions):** each, with the human's words.
14. **Gate build:** command, commit, result, finish time, total time, test counts.
15. **Still open:**
    - image signing;
    - prod deployment (spec §10);
    - the `web-journey` CI job's timeouts (D16) and its first run;
    - the sample draft as dev's current HIPAA ruleset (D9);
    - the reCAPTCHA question if it never arose;
    - every RGW-4 item D3 leaves open;
    - every older carried item, as is.
16. **PROC-08:** "Pending human approval."

- [ ] **Step 3: Commit**

```bash
git add docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md
git add platform/README.md
git add docs/superpowers/evidence/RGW-5-gate.md
git commit -m "Record the RGW-5 gate evidence"
```

Then stop for PROC-08. Silence is not approval.
