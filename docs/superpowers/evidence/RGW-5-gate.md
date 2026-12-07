# RGW-5 — Rule Governance Workbench hosting and the dev AI journey: evidence

- Spec: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` (Gate A, approved 2026-12-05)
- Plan: `docs/superpowers/plans/2026-12-07-rgw-5-hosting-and-dev-journey.md` (Gate B on 620493a, recorded at d34f366)
- Branch: `worktree-comply-crawler-normalizer-scan`. Sections 1 to 8 are local only. Until Task 8, nothing was pushed, planned, applied or deployed, and no Google Cloud call was made.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| Plan | 620493a | Plan RGW-5: comply-web hosting, the web origin and the approved dev AI journey, for Gate B |
| Gate B record | d34f366 | Record Gate B approval of the RGW-5 hosting and dev journey plan |
| 1 | f3ee2f7 | Offer a reload when a page cannot load after a deploy, and count a failed first navigation |
| 2 | 9ad066f | Keep disabled commands focusable with their hint, name the proposal, and close the RGW-4 review items |
| 3 | 4d335bf | Define comply-web and the API's one web origin in Terraform, with dev-only AI settings that stay off |
| 3 (fix) | f581c3d | Validate the AI cost rates and describe every new Terraform variable |
| 4 | fd03f76 | Add the dev sample-draft and read-only ai-usage steps to the bootstrap job |
| 5 | 48317b1 | Add offline-tested scripts for the RGW-5 web check, the one AI run and its cost table |
| 6 | 8d6f814 | Document the dev AI settings and the RGW-5 dev steps in the runbooks |
| 7 (fix) | 6c570fa | Name the comply-web policy test in lowerCamel so the traceability check accepts it |
| 7 | (this commit) | Record the RGW-5 local checks and the security and accessibility passes |

Every task had a per-task review:
- Tasks 1, 2, 4, 5 and 6 had no Critical or Important findings on the first review; their Minor findings are deferred to the final review.
- Task 3 had two Important findings, both caused by the plan. The human chose "Fix both (Recommended)" (section 13). The re-review of f581c3d found both addressed.
- 6c570fa fixes a test name that the Task 7 build found (section 13).
- Minor findings were deferred to the final review. The ledger holds them: `.superpowers/sdd/2026-12-07-rgw-5-hosting-and-dev-journey/progress.md`.

## 2. What is now verified locally

RGW-TF-01 (`T`) and RGW-OPS-01 (`P`) are register rows in section A.24, still PLANNED until Task 9. Test titles are exact.

| Requirement | Where | Proof |
|---|---|---|
| RGW-TF-01 | `InfraPolicyTest` (comply-traceability-check) | `RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin`, `RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn` |
| RGW-TF-01 | Terraform, offline | `validate` of `env/dev` and `env/prod` in a scratch copy (`init -backend=false`, existing provider cache): "Success! The configuration is valid." for both; `terraform fmt -recursive -check infra/terraform` clean |
| RGW-WEB-02 | `app.spec.ts` | `RGWWEB02 asks for a reload when a page cannot load because Comply was deployed again`, `RGWWEB02 shows no reload notice when a page fails for another reason` |
| RGW-UX-05 | `app.spec.ts` | `RGWUX05 counts a failed first navigation as the first, so focus still follows the next page` |
| RGW-UX-03, RGW-UX-05 | `features/proposals/workbench-page.spec.ts` | New: `RGWUX03 RGWUX05 names the proposal's unit in the page heading once it is loaded`, `RGWUX04 shows no role note before the session answers`. Changed (section 5): `RGWUX03 offers reject without a preselected reason and enables it once one is chosen`, `RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading` |
| RGW-UX-04, RGW-UX-05 | `features/drafts/draft-page.spec.ts` | New: `RGWUX04 RGWUX05 opens the confirmation as an alert dialog that describes its consequence and returns focus`, `RGWUX04 sends nothing when the operator cancels the reject confirmation, and keeps the reason`, `RGWUX05 keeps reject draft focusable without a reason, announces why, and sends nothing on a click`, `RGWUX04 RGWUX05 keeps a busy publish button focusable and opens no second confirmation from it`. Changed (section 5): `RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus` |
| RGW-UX-04 | `features/drafts/publication-store.spec.ts` | `RGWUX04 says the page may be out of date when the draft cannot be read after a command`, `RGWUX04 keeps the failure and adds the same note when neither the command nor the read succeeds` |
| RGW-UX-04 | `features/drafts/draft-actions.spec.ts` | Changed (section 5): `RGWUX04 offers a reviewer validate, approve and reject only in the states that allow them`, `RGWUX04 offers nothing on a closed draft or without a session` |
| RGW-UX-01 (drafts list) | `features/drafts/drafts-page.spec.ts` (new file) | `RGWUX01 lists drafts in a captioned table with links, counts and the creation time in UTC`, `RGWUX01 says how a draft appears when there is none`, `RGWUX01 loads the next page with the cursor and appends it`, `RGWUX01 shows a failed read as an alert, not as an empty list` |
| RGW-OPS-01 (bootstrap steps) | `DatabaseBootstrapIT` (comply-adapters, Testcontainers PostgreSQL) | `RGWOPS01_theSampleDraftStepCopiesOneHipaaSubtreeIntoANewDraftOnceAndOnlyWhenAllowed`, `RGWOPS01_theAiUsageStepReportsOneDraftsCallsTokensCostAndProposalsReadOnly` |
| RGW-OPS-01 (scripts) | `ops/rgw5/test_rgw5.py`, 9 tests | `test_a_run_passes_only_when_staged_with_proposals`, `test_the_run_refuses_a_draft_id_that_is_not_a_uuid_before_reading_the_config`, `test_the_run_calls_the_endpoint_once_with_no_body_and_a_long_timeout`, `test_page_checks_require_the_exact_connect_src_and_the_security_headers`, `test_config_checks_compare_the_key_without_returning_it`, `test_preflight_checks_allow_only_the_web_origin`, `test_fetch_returns_status_headers_and_body_from_a_local_server`, `test_the_cost_table_reads_the_job_lines_and_sums_in_dollars`, `test_config_must_still_be_private` |

Unit: 97 tests in 20 files (RGW-4: 82 in 19). Playwright against the fakes: 18 tests (unchanged). Ops: 9 in `ops/rgw5` and 9 in `ops/p5b`. Java: 2 more unit tests in `InfraPolicyTest` and 2 more integration tests in `DatabaseBootstrapIT` (section 8).

RGW-OPS-01 itself is proven only by the dev run in Task 8 (sections 9 to 12). The tests above prove the tools that run it.

## 3. Gaps closed

RGW-4 "Still open" items tagged RGW-5 (RGW-4-gate.md section 12):

- A tab left open across a deploy: closed. Test: `RGWWEB02 asks for a reload when a page cannot load because Comply was deployed again` and `RGWWEB02 shows no reload notice when a page fails for another reason`.
- `comply-web` Terraform and `COMPLY_WEB_ORIGINS`: closed locally. Test: `RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin`, plus the offline `validate`. The applied service and its origin are checked on dev by `web_check.py` (Task 8).
- Image registry, the dev deploy and the one dev AI run: not closed by Tasks 1 to 6. Task 8 does them, each step with its own approval.
- Image signing: not closed. It is out of scope (D1) and stays open.
- reCAPTCHA hosts in the CSP: not closed. Task 8 checks sign-in on dev. If reCAPTCHA is needed, the step stops for a new decision (D13).
- The journey does not verify a Firebase token: not closed locally. The operators' sign-in on dev in Task 8 proves the token path (D14).
- The `web-journey` CI job's timeouts and first run: not closed. It stays open (D16) and is for a human.

RGW-4 review items that D3 closes:

- The workbench role note shows before `/v1/me` answers: `RGWUX04 shows no role note before the session answers`.
- `skip(1)` counts a failed first navigation: `RGWUX05 counts a failed first navigation as the first, so focus still follows the next page`.
- Reject has no hint while disabled: `RGWUX03 offers reject without a preselected reason and enables it once one is chosen` (workbench) and `RGWUX05 keeps reject draft focusable without a reason, announces why, and sends nothing on a click` (draft page).
- The focused `h1` does not name the proposal: `RGWUX03 RGWUX05 names the proposal's unit in the page heading once it is loaded`.
- The drafts list has no unit test: `drafts-page.spec.ts`, 4 tests (section 2).
- A failed re-read after a command shows success beside a stale draft: `RGWUX04 says the page may be out of date when the draft cannot be read after a command`, and `RGWUX04 keeps the failure and adds the same note when neither the command nor the read succeeds`.
- `toMatchObject` in `draftActions` cases: the three become `toEqual` (section 5).
- The dialog options are not unit-asserted, and the I1 helper passes `ariaDescribedBy` itself: `RGWUX04 RGWUX05 opens the confirmation as an alert dialog that describes its consequence and returns focus` asserts the options as `draft-page.ts` passes them.
- The reject Cancel path is untested: `RGWUX04 sends nothing when the operator cancels the reject confirmation, and keeps the reason`.
- Draft command buttons lose focus while busy: `RGWUX04 RGWUX05 keeps a busy publish button focusable and opens no second confirmation from it`.
- `web/.gitignore` no longer ignores `/coverage` and `/out-tsc`: both lines are back (9ad066f). There is no test for this.

## 4. Gate B decisions applied

Approved by the human on 2026-12-07 with the words "Approve gate b", on 620493a, with D1–D18 as written; recorded at d34f366.

The decisions, copied verbatim from the plan's "Decisions for Gate B" (D17 is repeated in section 5):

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

## 5. PROC-04: changed assertions

No assertion was removed or loosened. The D17 list, verbatim from the plan:

17. **D17: PROC-04.** Nine assertions change, all in Task 2:
    - `workbench-page.spec.ts`: `expect(button('Reject proposal')?.disabled).toBe(true|false)` becomes `expect(rejectDisabled()).toBe(true|false)`, twice in "RGWUX03 offers reject without a preselected reason and enables it once one is chosen" and twice in "RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading".
    - `draft-page.spec.ts`, in "RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus":
      - `expect(button('Reject draft…')?.disabled).toBe(true)` becomes `expect(disabled('Reject draft…')).toBe(true)`;
      - `expect(button('Validate draft')?.disabled).toBe(true)` becomes `expect(disabled('Validate draft')).toBe(true)`.
    - Why: the buttons move from native `disabled` to `aria-disabled` (D3). The new helpers assert both that the button is not natively disabled and that `aria-disabled` is `true` or `false`. New assertions check that a click while disabled sends nothing. Each is as strict as before or stricter.
    - `draft-actions.spec.ts`: three `toMatchObject` become `toEqual` with the full object, in "RGWUX04 offers a reviewer validate, approve and reject only in the states that allow them" (two) and "RGWUX04 offers nothing on a closed draft or without a session" (one). This tightens them.

Checked with `git diff f3ee2f7 9ad066f` on the three spec files. The removed `expect` lines are exactly these nine:
- `workbench-page.spec.ts`: 4. Each is `expect(button('Reject proposal')?.disabled).toBe(true|false)`, which becomes `expect(rejectDisabled()).toBe(true|false)`.
- `draft-page.spec.ts`: 2. These are `Reject draft…` and `Validate draft`, which become `disabled(…)`.
- `draft-actions.spec.ts`: 3. Each `toMatchObject` becomes `toEqual` with `publish: false, notes: []` added.

The Task 2 report said 3 workbench assertion changes, but the diff has 4, as D17 says. This list holds 4 there: 4 in workbench-page.spec.ts, 2 in draft-page.spec.ts and 3 in draft-actions.spec.ts, 9 in all.

The new helpers `rejectDisabled()` and `disabled(name)` each assert that the native `disabled` is `false`, then read `aria-disabled`. Both are stricter than before.

Other test-code changes, none of them an assertion:
- `draft-page.spec.ts`: the `open` mock's parameter type was widened to `MatDialogConfig<ConfirmData> & { data: ConfirmData }`. Each config is now recorded in `opened`. Two import lines changed: `MatDialogConfig` and `CONFIRM_CONSEQUENCE_ID`.
- `app.spec.ts`: one import line changed (`type Routes` added), and the `RELOAD` import was added.
- Task 3, `InfraPolicyTest`: two tests were added. No existing assertion changed.
- Task 4, `DatabaseBootstrapIT`: two tests were added. `@Implements` gained `RGW-OPS-01`. The `run()` helper now takes `List<String> arguments`. Its failure-message label uses `arguments.get(0)` instead of `step`, and the condition it checks (`doesNotContain(value)` for every password) is unchanged.
- Task 5: `ops/rgw5/test_rgw5.py` is new. The `ops/p5b` tests are unchanged.
- 6c570fa: `RGWTF01_comply_webRunsAs…` was renamed to `RGWTF01_complyWebRunsAs…` (section 13). The method body is unchanged, so no assertion changed.
- `web/e2e` and `web/e2e-journey`: unchanged.

## 6. Security pass

Spec §8 check, run on 2026-12-07 against the tree at 8d6f814. The scan in the "Secrets" row covers the committed tree at 8d6f814.

| Check | Result | Where |
|---|---|---|
| Untrusted text | Pass | `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing. `lint:rules`: "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." The heading's locator is interpolated (`for <code>{{ named.unitLocator }}</code>` in `workbench-page.html`) |
| Storage | Pass, unchanged from RGW-4 | `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment at `web/src/app/core/auth/firebase-identity-client.ts:9` |
| Reload | Pass | `reload()` is called only from the "Reload page" button's `(click)` in `app.html`. The `NavigationError` handler only sets the notice, and only when the error matches `/dynamically imported module\|Importing a module script failed/i`. `RGWWEB02 asks for a reload …` checks that reload is not called until the click, then called once. `RGWWEB02 shows no reload notice when a page fails for another reason` checks the other errors |
| CSP | Pass | `git diff 42a0f9d -- web/nginx` is empty. `web_check.py` checks the served CSP on dev (Task 8) |
| comply-web account | Pass | `RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin` passes. `grep -n "secret" infra/terraform/modules/cloudrun-web/main.tf` prints one line, the header comment `4:# the API checks. No VPC access, no secrets, no database; scales to zero.` A case-insensitive grep for `secret`, `value_source` and `secret_key_ref` finds nothing else |
| CORS | Pass | `COMPLY_WEB_ORIGINS = local.web_origin` (`modules/comply-stack/main.tf:288`). `web_origin` is `https://comply-web-${data.google_project.this.number}.${var.region}.run.app` (`:249`), and the same value goes to the web module (`:332`). `web_check.py` checks that a foreign origin is refused on dev (Task 8) |
| AI grant | Pass | `RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn` passes. `grep -n "ai_" infra/terraform/env/prod/main.tf` prints nothing |
| Bootstrap | Pass | `RGWOPS01_theSampleDraftStepCopiesOneHipaaSubtreeIntoANewDraftOnceAndOnlyWhenAllowed` checks that `sample-draft` exits 3 without `COMPLY_ALLOW_SAMPLE_DRAFT=true` and 2 for a bad locator. `RGWOPS01_theAiUsageStepReportsOneDraftsCallsTokensCostAndProposalsReadOnly` checks that `ai-usage` is read only. The IT's `run()` asserts that no step's output holds any password |
| Scripts | Pass | No token, password or key reaches a result file. Tests: `test_the_run_calls_the_endpoint_once_with_no_body_and_a_long_timeout` and `test_config_checks_compare_the_key_without_returning_it` |
| Dependencies | Pass, equal to RGW-4 | `git diff 42a0f9d -- web/package.json web/package-lock.json` is empty. `npm --prefix web audit --omit=dev`: 4 high severity vulnerabilities, all through firebase, equal to RGW-4. `npm --prefix web ci` reports 9 vulnerabilities (6 high, 3 critical) over all dependencies, also equal to RGW-4 |
| Secrets | 3 findings, all reviewed false positives (human decision 2026-12-07) | The committed `web`, `infra`, `ops`, `docs/runbooks`, `platform/comply-api/src/main/resources/application.yaml` and `.gitleaks.toml` at 8d6f814 were exported with `git archive` and scanned with gitleaks v8.28.0. The image was already local and not pulled. Command: `dir .` from `-w /repo`, `--config /repo/.gitleaks.toml --redact --exit-code 1`. Result: `scanned ~541332 bytes (541.33 KB)`, `leaks found: 3`, all rule `property-password-literal`. Listed below. No allowlist or ignore entry was added, and the scan was not run again |

The three findings. The SHA-256 prefix and length are of the matched group; no value is shown.

| Finding | Rule | SHA-256 prefix, length | Reason it is not a secret |
|---|---|---|---|
| `infra/terraform/modules/secrets/main.tf:24` | property-password-literal | `354f72840ad2`, 7 | A Secret Manager reference. This is the known false positive from the human decision of 2026-11-23. Its `.gitleaksignore:50` fingerprint carries a commit SHA, so it applies only to history scans, not to this `dir` scan |
| `infra/terraform/modules/comply-stack/db-bootstrap.sh:45` | property-password-literal | `28c6e3f37abf`, 20 | Shell indirection (`eval "PGPASSWORD=\"\$…`). The matched text contains `$` and quotes, so it is not a literal |
| `docs/runbooks/operations.md:272` | property-password-literal | `52feaee3797a`, 26 | A Secret Manager secret name in a `gcloud secrets versions access --secret=…` command. The same name is defined in `infra/terraform/modules/comply-stack/main.tf` |

None of the three lines changed in RGW-5. They were last changed in f0262bd, 9c20886 and dec127c, all before 42a0f9d. They appear because this is the first committed-tree scan to cover `infra`, `ops` and `docs/runbooks`; RGW-2 to RGW-4 scanned `web` and a few named files.

Deviation in method: the worktree guard refused the brief's `docker run` with a trailing pipe and `echo`, so the scan ran with no trailing pipe and the same arguments. A second pass wrote a redacted JSON report to a separate scratch folder so the findings could be listed by path:line only.

## 7. Accessibility pass

Checked by reading the code and the unit tests. It was not run in a browser.

| Item | Result |
|---|---|
| Notice | `role="alert"` on a `div` that holds the fixed text and a real `<button type="button">Reload page</button>`. The handler calls no `focus()`, so focus stays where the operator was. **Not unit-tested:** no test asserts that focus is kept when the notice appears. The `.updated` class has no styles yet (a deferred Task 1 minor) |
| Disabled controls | Pass. Accept (since RGW-4), Reject proposal, Validate draft, Approve draft, Publish draft… and Reject draft… use `disabledInteractive`, so they stay in the tab order with `aria-disabled` instead of `disabled`. A click while disabled sends nothing (unit-tested). Reject proposal points to `reject-hint` and Reject draft… to `draft-reject-hint` by `aria-describedby`, only while no reason is chosen. Both hints read "Choose a reason before rejecting." |
| Heading | Pass. The focused `h1` reads "Review proposal for <unit locator>" (`RGWUX03 RGWUX05 names the proposal's unit in the page heading once it is loaded`) |
| Focus | Pass. A failed first navigation no longer skips the next page's focus handling (`RGWUX05 counts a failed first navigation as the first, so focus still follows the next page`) |
| Drafts list | The table has a caption, `scope="col"` headers and `scope="row"` source cells. The caption is unit-tested (`RGWUX01 lists drafts in a captioned table …`). **Not unit-tested:** that the headers carry `scope` |
| Unchanged from RGW-4 | The axe journey (`web/e2e-journey`) was not changed (no diff since 42a0f9d). It was not run here because the journey API is not part of this plan's checks. Its RGW-4 result stands: 13 scans, zero violations (`RGW-4-gate.md:97`) |
| Not covered | A screen-reader run and a contrast check by hand |

## 8. Local checks

From a clean `npm --prefix web ci`, from the worktree root, on 2026-12-07. Items 1 to 10 ran at 8d6f814; the Java build ran at 6c570fa.

| # | Command | Result |
|---|---|---|
| 1 | `npm --prefix web ci` | added 567 packages, audited 568; allow-scripts warning only |
| 2 | `npm --prefix web run api:check` | "Generated API types match admin-catalog.yaml." |
| 3 | `npm --prefix web run lint` | "All files pass linting." |
| 4 | `npm --prefix web run lint:rules` | "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." |
| 5 | `npm --prefix web test` | Test Files 20 passed (20); Tests 97 passed (97) |
| 6 | `npm --prefix web run build` | initial total 617.00 kB raw (main 608.43 kB, styles 8.58 kB), 144.68 kB transfer; no budget warning |
| 7 | `npm --prefix web run e2e:image` | image `comply-web:e2e` built |
| 8 | `npm --prefix web run e2e` | 18 passed (26.5s) |
| 9 | `python3 -I -B -m unittest discover -s ops/rgw5 -p 'test_*.py'`; the same for `ops/p5b` | Ran 9 tests, OK; Ran 9 tests, OK |
| 10 | Terraform offline, scratch copy: `init -backend=false -input=false -plugin-dir=<env>/.terraform/providers`, `validate -no-color` for dev and prod; `terraform fmt -recursive -check infra/terraform` | dev "Success! The configuration is valid."; prod "Success! The configuration is valid."; fmt no output, exit 0 |
| 11 | `DOCKER_HOST=… ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-4` | BUILD SUCCESS, all 8 modules, at 6c570fa. Total time 10:35 min, finished 2026-12-07T14:37:34-05:00. `pgrep -fl java \| grep plexus-classworlds` printed nothing before it. Tests: 870 run, 0 failures, 0 errors, 0 skipped (unit 540, integration 330), summed from the 225 `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files. That is RGW-4's 866 plus the two `InfraPolicyTest` and two `DatabaseBootstrapIT` tests. `TraceabilityIT`: Tests run: 1, Failures: 0, Errors: 0. RGW-TF-01 and RGW-OPS-01 belong to phase RGW-5, which is not due at `-Dcomply.phase=RGW-4`, so the check classes them as "pending" (`Traceability.java:137`; the state is computed, not printed to the log) |

Bundle (Task 2, 9ad066f, the same as item 6): initial total 617.00 kB raw (main 608.43 kB, styles 8.58 kB), 144.68 kB transfer. Lazy chunks: draft-page 90.69 kB, unnamed 26.51 kB, workbench-page 18.77 kB, queue-page 6.85 kB, drafts-page 3.42 kB, and two small unnamed chunks of 2.21 kB and 717 B. RGW-4 was 616.06 kB raw and 144.37 kB transfer.

The first run of item 11, at 8d6f814, ended in BUILD FAILURE. `TraceabilityIT.DECTRACE_PROC02_promptSpecPlanTestsAndCodeAlign` reported `rule 4: InfraPolicyTest#RGWTF01_comply_webRunsAs… lacks ID prefix + lowerCamel description`. 6c570fa fixed the name (section 13), and item 11 above is the run after that fix.

Lock files: `infra/terraform/env/dev/.terraform.lock.hcl` and `env/prod/.terraform.lock.hcl` hash `dfeee6b0c905ba9c20264db710b62cd9d957baf1878261a81819a57e64a84c94` before and after every check. Neither file was staged. No `terraform` command ran inside `infra/terraform/env/*`.

## 9. Dev deploy

Pending: Task 8 / Task 9.

## 10. The AI run and the review (RGW-OPS-01)

Pending: Task 8 / Task 9.

## 11. Cost

Pending: Task 8 / Task 9.

## 12. Read back

Pending: Task 8 / Task 9.

## 13. Plan deviations (human decisions)

Pending: Task 8 / Task 9. Recorded in Task 7:

1. **Task 3 review, two Important findings.** Both were mandated by the plan. Human answer: "Fix both (Recommended)". f581c3d adds whole-number, non-negative validations on the two AI cost-rate variables, and descriptions on every new Terraform variable. As a result, `sensitive = true` on `firebase_api_key` in `env/dev` and `env/prod` sits after a blank line, so `terraform fmt` stays clean. Four `.tf` files therefore differ from the plan's code.
2. **Task 7, the test name.** The plan's name `RGWTF01_comply_webRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin` failed traceability rule 4: the description after the ID must be lowerCamel, with no underscore. Human answer: "Rename it (Recommended)". 6c570fa renames it to `RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin` in `InfraPolicyTest` and in the plan (lines 1275 and 2934). No assertion changed (section 5).
3. **Task 7, the secret scan.** The committed-tree gitleaks scan found 3 `property-password-literal` matches (section 6), none on a line RGW-5 changed. Human answer: "Record as false positives (Recommended)". They are recorded in section 6 by path:line, SHA-256 prefix and length, with the reason each is not a credential. No allowlist or ignore entry was added.

## 14. Gate build

Pending: Task 8 / Task 9.

## 15. Still open

Pending: Task 8 / Task 9.

## 16. PROC-08

Pending: Task 8 / Task 9.
