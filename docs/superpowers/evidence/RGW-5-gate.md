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
| 7 | 439d33a | Record the RGW-5 local checks and the security and accessibility passes |
| 7 (review fix) | aec7499 | Record the secret-scan decision in the RGW-5 deviations |
| Final review fix | 707e38f | Make the RGW-5 dev runbook steps runnable as written |
| 8 (fix) | d26b7da | Reach Vertex AI's global endpoint when the AI location is global |
| 8 (fix) | 139826f | Give each agent stage prompt the exact output schema (prompt v2) |
| 8 (fix) | 26f40b9 | Treat a unit with no published body as NEW (change-impact v3) |
| 8 | da33e04 | Record the RGW-5 dev deploy, the AI runs and the two-operator review |
| 9 | (this commit) | Record the RGW-5 gate evidence |

Every task had a per-task review:
- Tasks 1, 2, 4, 5 and 6 had no Critical or Important findings on the first review; their Minor findings are deferred to the final review.
- Task 3 had two Important findings, both caused by the plan. The human chose "Fix both (Recommended)" (section 13). The re-review of f581c3d found both addressed.
- 6c570fa fixes a test name that the Task 7 build found (section 13).
- Minor findings were deferred to the final review. The ledger holds them: `.superpowers/sdd/2026-12-07-rgw-5-hosting-and-dev-journey/progress.md`.
- The final review (42a0f9d..aec7499) asked for documentation fixes only. 707e38f made them, and the controller re-reviewed it as clean.
- The three Task 8 fixes were each approved by the human before any code changed, and each was written test first (section 9).

## 2. What is now verified locally

RGW-TF-01 (`T`) and RGW-OPS-01 (`P`) are register rows in section A.24. Task 9 marks both IMPLEMENTED. Test titles are exact.

Tests added by the Task 8 fixes (section 9): `GCP07_aRegionUsesItsRegionalHostAndGlobalUsesTheGlobalHost`, `AGT23_eachStagePromptCarriesTheExactSchemaTheGateEnforces`, `AGT12_aUnitWithNoPublishedBodyIsNewWhateverTheModelSays` and `AGT12_theChangeImpactPromptSaysAnUnpublishedUnitIsNew`. `RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn` was extended for `ai_vertex_location`.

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

Closed on dev by Task 8 (section 9):
- **Image registry:** `comply-api` and `comply-web` were pushed to the P5b registry and deployed by digest.
- **The dev deploy:** Apply 1 created `comply-web` and set the API's `COMPLY_WEB_ORIGINS`. `web_check.py` passed both times: 23 checks covering the CSP, the security headers, `/config.json` and the CORS preflight that refuses a foreign origin.
- **The dev AI run:** attempt 5 staged one proposal, which two operators reviewed and published through the UI (sections 10 and 12).
- **Firebase token:** both operators signed in on dev through comply-web, and the API accepted their tokens (D14).
- **reCAPTCHA:** not needed; sign-in showed no CSP violation.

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

Changes from the three Task 8 fixes. Checked with `git diff 707e38f 26f40b9` on the Java test files. Each fix was approved by the human (section 13); none removes or loosens a check:
- `AgentWorkflowTest`:
  - the expected prompt versions change from `"change-impact.v1", "rule-proposal.v1", "verifier.v1", "rule-proposal.v1", "verifier.v1"` to `"change-impact.v3", "rule-proposal.v2", "verifier.v2", "rule-proposal.v2", "verifier.v2"`, still `containsExactly`;
  - `verifier.promptVersion()` is expected as `"verifier.v2"` instead of `"verifier.v1"`.
  - Why: the prompts moved to new versions (prompt v2, change-impact v3), and old versions stay renderable.
- `AgentWorkflowTest.AGT12_onlySubstantiveAndNewUnitsAreProposed`: no assertion changed. Its draft now gives both units a published body, so the model's `EDITORIAL` and `UNCHANGED` answers still stand under the new rule that an unpublished unit is `NEW`.
- `VertexModelGatewayTest`: the request fixture and one rendered prompt use `change-impact.v3` instead of `change-impact.v1`. These are inputs; no assertion changed.
- `InfraPolicyTest.RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn`:
  - the API's `COMPLY_AI_VERTEX_LOCATION` is expected as `coalesce(var.ai_vertex_location, var.region)` instead of `var.region`;
  - prod's `doesNotContain` list gains `ai_vertex_location`, which is stricter;
  - three new assertions pin the variable's empty default in the stack and in dev, and dev's pass-through.
- `PromptTemplatesTest`: `@Implements` gains `AGT-12`, for the new test.
- New tests, nothing changed in them: `StagePromptSchemaTest` (new file), `GCP07_aRegionUsesItsRegionalHostAndGlobalUsesTheGlobalHost`, `AGT12_aUnitWithNoPublishedBodyIsNewWhateverTheModelSays` and `AGT12_theChangeImpactPromptSaysAnUnpublishedUnitIsNew`.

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

**Step 1, images** (human approval 2026-12-12, "Approve publishing container images"). Built from this worktree at
`707e38f` and pushed to `us-central1-docker.pkg.dev/comply-dev-p5b/comply/`. Each digest was read with
`docker inspect` and matches `gcloud artifacts docker images list`.

| Image | Tag | Digest |
|---|---|---|
| comply-api | `707e38f` | `sha256:e0d17a1598918d0029b7c174f148659a56ac3e3989d325b1d51e4bab13d21e4a` |
| comply-web | `707e38f` | `sha256:50bd831467b9f8646f325680f1446facb7bad8850e7c8fe8cf45b6d2503af8e7` |

The API image was built with `spring-boot-maven-plugin:3.5.8:build-image`, invoked from the command line as in P5b:
the repo's Boot 3.5.6 plugin talks Docker API 1.24, and Docker 29 needs at least 1.40. No repo file changed for this.
The scan worker and ingestion keep their P5b digests.

**Step 2, plan Apply 1** (human approval 2026-12-12). The session scratchpad had been cleared, so the human approved
rebuilding the dev variables file and the P5b config. Every value came from the live project: the image digests
from the running services and jobs, `github_repository` from the WIF provider condition, `operator_tenant_id` from
the API's environment, the Identity Platform tenant `p5b-operator-wt2gc` and both operator emails from Identity
Platform. The `p5b-web` browser key went straight into the 0600 config without being displayed (SHA-256 prefix
`83db72c32d62`, length 39). The operator passwords cannot be recovered, so the human enters them.
`terraform init -lockfile=readonly` installed the new `web` module; the uncommitted lock file's hash was unchanged.

An untargeted plan showed 7 to add, 7 to change and 2 to destroy. The extra changes were the drift P5b already saw:
scheduler `retry_config`, the dashboard JSON, the scan worker's empty `scaling` block, two Pub/Sub service-agent
IAM members replaced because a project data read was deferred, and the outbox age alert (a P5b gap; its metric is
not exported). As in P5b, the plan was redone with `-target` for the expected resources: **4 to add, 2 to change,
0 to destroy**. Created: the `web` service account, its `serviceAccountUser` grant, `aiplatform.googleapis.com` and
`comply-web`. Updated in place: `comply-api` (image `e0d17a15…`, `COMPLY_WEB_ORIGINS`, the `COMPLY_AI_*` settings
with the flag `false`) and `comply-db-bootstrap` (script, `COMPLY_ALLOW_SAMPLE_DRAFT=true`).

**Step 3, Apply 1** (human approval 2026-12-12, 14:50Z). `Apply complete! Resources: 4 added, 2 changed, 0 destroyed.`

| Check | Result |
|---|---|
| `terraform output web_uri` | `https://comply-web-650691875189.us-central1.run.app` (as expected) |
| comply-web | revision `comply-web-00001-g5w`, 100% traffic; `GET /` 200 |
| API revision | `comply-api-00004-vf4` → `comply-api-00005-ff8`, 100% traffic |
| API logs | `Migrating schema "comply" to version "13 - rule proposal by draft locator"`, `Successfully applied 1 migration … now at version v13`, `Started ComplyApiApplication in 14.975 seconds`; no ERROR lines |
| API health | `/readyz` 200 `{"status":"UP"}`, `/livez` 200. (The plan named `/v1/health`, which answers 401 without a token; the probes use `/readyz` and `/livez`.) |
| Unchanged | scan worker `comply-scan-worker-00002-h68`; ingestion job generation 3 |

**Step 4, sample draft** (human approval 2026-12-12). The `drafts` step (execution `comply-db-bootstrap-jb2pd`)
printed no rows: dev held no open draft. The human first chose `ecfr:45/164/C/164.308(a)(1)(ii)`; execution
`comply-db-bootstrap-sbrt8` was refused by the count guard before any insert (`the locator must hold 1 to 4
REQUIREMENT or APPLICABILITY units, found 5`: (ii) itself and (A) to (D)); Cloud Run's job retries repeated the
refusal 4 times, and nothing was written. The human then chose `ecfr:45/164/C/164.308(a)(1)(ii)(A)` (risk
analysis). Execution `comply-db-bootstrap-r4dzw`:

```
sample|b935750f-411d-49b4-9f25-dc6e3ccc43cf|DRAFT_PARSED|1|1
```

Draft `b935750f-411d-49b4-9f25-dc6e3ccc43cf`: 1 unit, 1 routed.

**Step 5, sign-in settings** (human: "You can make the console changes", 2026-12-12). Made through the APIs rather
than the console, adding to the existing values:

- Identity Platform authorized domains: `comply-dev-p5b.firebaseapp.com`, `comply-dev-p5b.web.app` (unchanged) plus
  `comply-web-650691875189.us-central1.run.app`.
- `p5b-web` browser key API targets: `identitytoolkit.googleapis.com` (unchanged) plus `securetoken.googleapis.com`
  (D13).

`python3 -I ops/rgw5/web_check.py <config>`: `checks=23 failed=- pass=True`
(`p5b-results/web-check-20261212T210527Z.json`).

The operator passwords were lost with the cleared scratchpad. By the human's choice, a script generated a random
password for each operator and piped it into Identity Platform (`accounts:update`) and the 0600 config, without
displaying it (reviewer SHA-256 prefix `d3af72c0080f`, publisher `27396367113a`, both length 32). Roles unchanged.
An API-level check signed in as each operator: tenant `p5b-operator-wt2gc`, reviewer roles `CATALOG_REVIEWER`,
`DERIVED_STATE_CHECK`, `SCAN_OPERATOR`, publisher `CATALOG_PUBLISHER`, and `GET /v1/me` 200 for both.

Operator sign-in at `web_uri` in a browser (the human, 2026-12-12): `operator-reviewer` signed in and saw the drafts
page. `operator-publisher` signed in and saw the drafts list: the sample draft (`ecfr-title45-hipaa`, Parsed,
created 2026-12-12 21:03 UTC, 0 awaiting review, 0 verifier failed) and four Published drafts from P5b (one NIST,
three HIPAA, 2026-12-03). The human reported no CSP errors in the browser console.

**Step 6, Apply 2, AI on** (human: "defaults" for the model and rates, then "Approve step 6", 2026-12-12). Dev
variables: `ai_proposals_enabled = true`, `ai_model_id = "gemini-2.5-flash"` (Vertex AI publisher model, GA in
us-central1), `ai_cost_input_micros_per_1k = 300`, `ai_cost_output_micros_per_1k = 2500`. Plan `rgw5-ai-on.tfplan`
with `-target` for the grant and the API: 1 to add (`roles/aiplatform.user` for `comply-api@`), 1 to change
(`comply-api`: the flag and the model ID; the empty `scaling` block is the known P5b drift), 0 to destroy. Applied
21:31Z: `Apply complete! Resources: 1 added, 1 changed, 0 destroyed.` API revision `comply-api-00006-znf`, 100%
traffic, `COMPLY_AI_PROPOSALS_ENABLED=true`, `COMPLY_AI_VERTEX_MODEL_ID=gemini-2.5-flash`; `/readyz` 200.

**Step 7, the AI run, attempt 1** (human approval 2026-12-12), started 21:36:15Z, five minutes after Apply 2:

```
status=200 state=FAILED_CLOSED reason=MODEL_ERROR proposals=0 elapsed=0.7s pass=False
```

Run `554f2001-4d41-4678-ae40-13ed4b8a1dd0`. The API's `agent_boundary` logs show the change-impact `MODEL_CALL_OUT`
and a `MODEL_CALL_BACK` `failed` / `MODEL_ERROR` 0.4 s later, with 0 tokens. Vertex AI's `request_count` metric shows
one `PredictionService.GenerateContent` call from the comply-api service account answered **404**: the grant and the
network path worked, but `gemini-2.5-flash` could not be called from this project, although Model Garden lists it
as GA. The gateway maps any non-2xx reply to `MODEL_ERROR` without logging the status (a finding for §15). Not run
again, per the plan.

**Apply 2b** (human approval 2026-12-12, model `gemini-3.1-flash-lite` chosen by the human). The rates come from the
Cloud Billing catalog, Vertex AI service `C7E2-9256-1C43`: SKU "Gemini 3.1 Flash Lite Regional Text Input -
Predictions" is $0.275/1M and "... Regional Text Output - Predictions" is $1.65/1M, giving `275` and `1650` micros per
1k. The targeted plan (`rgw5-ai-on-2.tfplan`) showed 0 to add, 1 to change, 0 to destroy: only the API's three AI env
values, plus the known empty-`scaling` no-op. The apply at 21:44:14Z made `comply-api-00007-5nw` serve 100 % of
traffic; `/readyz` 200. The draft read back as `DRAFT_PARSED`, version 0, with no proposals.

**Step 7, attempt 2** (human approval 2026-12-12), started 21:45:26Z:

```
status=200 state=FAILED_CLOSED reason=MODEL_ERROR proposals=0 elapsed=0.8s pass=False
```

Result `p5b-results/ai-run-20261212T214527Z.json`. Not run again. The cause was found with free `countTokens` calls,
which generate nothing:

| model | `us-central1` | `global` |
|---|---|---|
| gemini-3.5-flash | 404 | 200 |
| gemini-3.1-flash-lite | 404 | 200 |
| gemini-2.5-flash, gemini-2.5-flash-lite, gemini-2.5-pro, gemini-2.0-flash-001 | 404 | 404 |

The 404 message reads "Publisher model ... was not found or your project does not have access to it". This project
can reach only the Gemini 3.x models, and only through the `global` endpoint (`aiplatform.googleapis.com`).
`VertexHttpTransport.forLocation` always builds `https://<location>-aiplatform.googleapis.com`, and the stack sets
`COMPLY_AI_VERTEX_LOCATION = var.region`, so the API cannot reach any model this project can use. That is a code and
Terraform gap, not an operations error (a finding for §15).

**The global-endpoint fix** (human approval 2026-12-12 for the code and Terraform change, the image rebuild, and the
plan and apply that follow). Test first: `GCP07_aRegionUsesItsRegionalHostAndGlobalUsesTheGlobalHost` and the updated
`RGWTF01_aiProposalsAndTheSampleDraftStayOffUnlessAnApprovedDevApplyTurnsThemOn` both failed, then passed.
- `VertexHttpTransport.forLocation("global")` now uses `https://aiplatform.googleapis.com`. Regions are unchanged.
- The new `ai_vertex_location` (empty means the region) sets `COMPLY_AI_VERTEX_LOCATION`. Dev passes it through and
  prod does not set it.
- Unit tests for `comply-adapters` and `comply-traceability-check` plus their dependencies: 541 run, 0 failed.
  `terraform fmt` and `validate` are clean.
- Commit `d26b7da`. Image `comply-api:d26b7da` is
  `sha256:32cd0207565f690ba98a234c4be9f63ed366f0f5aefac3b21e57e7f6a0fe4796`.
- Rates: the global SKUs "Gemini 3.1 Flash Lite Global Text Input - Predictions" ($0.25/1M) and "... Global Text
  Output - Predictions" ($1.50/1M), giving `250` and `1500`.

**Apply 2c**, plan `rgw5-ai-on-3.tfplan`, 0 to add, 1 to change, 0 to destroy (the API image, the location and the
two rates, plus the known empty-`scaling` no-op). Applied at 22:08:30Z. `comply-api-00008-hj4` serves 100 % of
traffic with `COMPLY_AI_VERTEX_LOCATION=global`; `/readyz` and `/livez` both 200.

**Step 7, attempt 3** (human approval 2026-12-12). The draft read back as `DRAFT_PARSED`, version 0, 1 unit, no
proposals. Started 22:19:14Z:

```
status=200 state=FAILED_CLOSED reason=SCHEMA_INVALID proposals=0 elapsed=1.3s pass=False
```

Result `p5b-results/ai-run-20261212T221916Z.json`. Not run again. The global endpoint worked: the change-impact
`MODEL_CALL_BACK` is `received` with 199 input and 51 output tokens. The `SAFE_OUTPUT` gate then `refused` it as
`SCHEMA_INVALID` (output hash `sha256:247899e5…a628fd`). By design only that hash is kept, so the model's text cannot
be read back. Likely cause (a finding for §15): the `PromptTemplates` instructions name the schema ("Schema
change-impact/1") without giving its shape, and `VertexModelGateway.body` sends only
`responseMimeType: application/json` with no response schema. So the model never sees the required `schemaVersion`
constant, the field names, the `ecfr:` locator pattern or the impact enum spelling, and the gate correctly refuses a
guessed shape. The fake model in the tests always answered with the exact shape, so the gap never showed before a live
call.

**The prompt v2 fix** (human approval 2026-12-12, option A: put each schema in its prompt, tested first, then the image
rebuild, plan and apply).
- Test first: the new `StagePromptSchemaTest.AGT23_eachStagePromptCarriesTheExactSchemaTheGateEnforces` failed on
  `CHANGE_IMPACT`, then passed. It reads the schema files the codec validates against, so the prompts and the gate
  cannot drift apart.
- `change-impact.v2`, `rule-proposal.v2` (with the predicate schema) and `verifier.v2` give the model the full
  minified JSON Schema. `AgentStage` uses v2. `explanation.v1` is unchanged: it is not part of this run, but it has
  the same gap (a finding for §15).
- The two workflow and gateway tests that check the prompt versions sent now expect v2. Rows already stored with v1
  stay valid: the V8 check accepts `v[1-9][0-9]*`.
- Unit tests for `comply-core`, `comply-adapters` and `comply-traceability-check` plus their dependencies: 542 run,
  0 failed. `AgentTablesIT`, `AgentObservabilityIT` and `AgentAdversarialIT`: 17 run, 0 failed.
- The longer prompts add about 1k input tokens per call, against a run budget of 400k tokens and $2.
- Commit `139826f`. Image `comply-api:139826f` is
  `sha256:5099b358edc67d41b42fe49307b1cec52af00953fe97f2a002497dcb11c473a3`.

**Apply 2d**, plan `rgw5-ai-on-4.tfplan`, 0 to add, 1 to change, 0 to destroy (the API image only, plus the known
empty-`scaling` no-op). Applied at 22:57:10Z. `comply-api-00009-x5d` serves 100 % of traffic with the global
location and `gemini-3.1-flash-lite`; `/readyz` and `/livez` both 200.

**Attempt 4** (human: "Yes", 2026-12-12). Before the run, the draft was unchanged: `DRAFT_PARSED`, version 0, 1 unit,
no proposals. A single `ai_run.py` call at 22:59:44Z gave `status=200 state=STAGED proposals=0 elapsed=1.4s
pass=False` (`p5b-results/ai-run-20261212T225946Z.json`, run `5422aba9-8e14-4faf-99d1-3aba630a1688`). **Fails the
pass rule** (it needs at least one proposal).
- The schema fix worked. The agent boundary logs show two allowed tool calls (evidence read and published-catalog
  search). Change-impact went out and came back with 368 input and 75 output tokens, and `SAFE_OUTPUT` passed.
- Change-impact then named no `NEW` or `SUBSTANTIVE` unit, so `ChangeImpact.targets()` was empty. Rule-proposal and
  verifier were never called, and an empty list was staged. The draft stays `DRAFT_PARSED`, version 0, no proposals
  (`ToolGateway.stageRuleProposals`: an empty list leaves the draft where it is).
- Logs keep only the output hash, so the class the model chose is not visible. Not yet known: whether a published
  body was supplied. `JdbcEvidenceReader.publishedBodies` matches the same source and request key, and the four P5b
  drafts were published under other keys, so the input most likely had no published body. In that case the right
  answer was `NEW`, and the model answered `EDITORIAL` or `UNCHANGED`.
- Findings for §15: run outcome `STAGED` with zero proposals reads as success. The prompt does not say that a unit
  with no published body is `NEW`.

**The NEW fix** (human: "Yes" to the code and v3 prompt fix with rebuild, plan and apply, 2026-12-12).
- Tests first:
  - Workflow test `AGT12_aUnitWithNoPublishedBodyIsNewWhateverTheModelSays`: the model answers `UNCHANGED` for an
    unpublished unit, and a proposal is still staged.
  - Prompt test `AGT12_theChangeImpactPromptSaysAnUnpublishedUnitIsNew`.
  - Both failed, then passed.
- The existing `AGT12_onlySubstantiveAndNewUnitsAreProposed` keeps its assertions. Its draft now gives both units
  published bodies, which the rule now needs for `EDITORIAL` and `UNCHANGED` to stand.
- A first version also added routed units the model left out as `NEW`. That broke six fixtures with unscripted
  calls, and it went beyond the approved rule, so I dropped it and its test. Only units the model lists are
  overridden.
- Code:
  - `ChangeImpact.withUnpublishedAsNew(published)`, applied in `AgentWorkflow` after the safe-output gate.
  - `change-impact.v3` adds "A unit with no entry in publishedBodies is NEW."
- Tests:
  - Unit tests for `comply-core`, `comply-adapters` and `comply-traceability-check` plus their dependencies: 544 run,
    0 failed.
  - `AgentTablesIT`, `AdminAiProposalApiIT`, `AgentObservabilityIT` and `AgentAdversarialIT`: 21 run, 0 failed.
- Commit `26f40b9`. Image `comply-api:26f40b9` is
  `sha256:8e92ffce93fb97d3845dc07c83ddc54cb8040b4bd23c341c03cd7df92b2c8f65`.

**Apply 2e**, plan `rgw5-ai-on-5.tfplan`, 0 to add, 1 to change, 0 to destroy (the image only, plus the known
`scaling` no-op). Applied at 23:30:42Z. `comply-api-00010-kmg` serves 100 % of traffic, with the AI settings
unchanged; `/readyz` and `/livez` both 200.

**Attempt 5** (human: "Yes run attempt 5", 2026-12-12). Before the run, the draft was unchanged: `DRAFT_PARSED`,
version 0, 1 unit, no proposals. A single `ai_run.py` call at 23:36:14Z gave `status=200 state=STAGED proposals=1
elapsed=2.7s pass=True` (`p5b-results/ai-run-20261212T233618Z.json`, run `dd96c1d4-fef1-4922-8fbf-f9eb9bc1fb67`,
proposal `9bd38f94-a712-425a-8049-a708297a01dd`). **Passes the Step 7 rule.**
- All three stages ran, and every `SAFE_OUTPUT` check passed. Model calls, as input / output tokens:

  | Stage | Input | Output |
  |---|---|---|
  | change_impact | 379 | 73 |
  | rule_proposal | 1282 | 325 |
  | verifier | 534 | 30 |
  | **Total** | **2195** | **428** |

  The verifier passed the proposal on its first try.
- At 250 and 1500 micros per 1k tokens, that is about 549 + 642 = 1,191 micros (about $0.0012). The Step 9 cost table
  is the record.
- Draft after the run: `DRAFT_AI_PROPOSED`, version 1, `aiProposed` 1, `verifierFailed` 0.

**Step 8, the review through the UI** (the human, 2026-12-13, reported "Approved draft"). Readback as
`operator-reviewer` after that report:
- **Validate at 14:19:13Z: FAILED.** Role `CATALOG_REVIEWER`, findings `PROPOSAL_UNDECIDED`: the proposal had not
  been decided yet.
- **Accept at 14:22:36Z: SUCCEEDED.** Proposal `9bd38f94` is `ACCEPTED`, `CATALOG_REVIEWER`, with no reason
  recorded. The proposal was `rule-proposal.v2` from `gemini-3.1-flash-lite`. Its required facts are
  `hipaa.covered_entity` and `hipaa.business_associate`. It lists one ambiguity, about whether ePHI handling also
  needs to be known.
- **Draft:** `DRAFT_AI_PROPOSED`, version 1, `accepted` 1. There is no validation after the accept and no approval.
  The draft is **not approved** yet.

The human then validated and approved again ("Validated and approved the draft again"). Readback:
- **Validate at 14:25:24Z: SUCCEEDED**, no findings.
- **Approve at 14:25:47Z: SUCCEEDED**, `CATALOG_REVIEWER`.
- **Draft:** `HUMAN_APPROVED`, version 3, `accepted` 1, `rejected` 0. Stages "proposals decided", "validated" and
  "approved" are done.
- Finding for §15: the first "approved" report came before any approval was recorded. The UI let the human believe
  the draft was approved after a failed validation. The accept also stored no reason.

The human then published as `operator-publisher` ("Published the draft as operator-publisher"). Readback:
- **Publish at 14:28:18Z: SUCCEEDED**, `CATALOG_PUBLISHER`.
- **Draft:** `PUBLISHED`, version 4, `accepted` 1.
- All four Step 8 stages are done: proposals decided, validated, approved and published. Dev's current HIPAA
  ruleset is now this sample's one accepted rule (`ecfr:45/164/C/164.308(a)(1)(ii)(A)`).

**Step 9, usage and cost** (human: "Approve step 9", 2026-12-13).
- `gcloud run jobs execute comply-db-bootstrap --args=ai-usage,b935750f-411d-49b4-9f25-dc6e3ccc43cf --wait`:
  execution `comply-db-bootstrap-q72sf`, 1 succeeded. It is read-only (`comply_migrator`).
- Its 14 log lines were saved with `gcloud logging read` (job `comply-db-bootstrap`, that execution) to
  `<scratchpad>/ai-usage.txt`, then run through `python3 -I ops/rgw5/cost_table.py`:

Draft `b935750f-411d-49b4-9f25-dc6e3ccc43cf`, now `PUBLISHED`.

| Run | Attempt | State | Reason | Iterations | Budget | Time |
|---|---:|---|---|---:|---|---:|
| `554f2001-4d41-4678-ae40-13ed4b8a1dd0` | 1 | `FAILED_CLOSED` | `MODEL_ERROR` | 0 | `WITHIN` | 0 s |
| `4947db60-6fb6-4436-9700-edf5f8f207cc` | 2 | `FAILED_CLOSED` | `MODEL_ERROR` | 0 | `WITHIN` | 0 s |
| `fd5bc7e5-799a-43e1-b77e-87caaadf0eac` | 3 | `FAILED_CLOSED` | `SCHEMA_INVALID` | 0 | `WITHIN` | 1 s |
| `5422aba9-8e14-4faf-99d1-3aba630a1688` | 4 | `STAGED` | - | 0 | `WITHIN` | 1 s |
| `dd96c1d4-fef1-4922-8fbf-f9eb9bc1fb67` | 5 | `STAGED` | - | 1 | `WITHIN` | 3 s |

Proposals: 1 ACCEPTED.

| Model | Stage | Calls | Input tokens | Output tokens (with thinking) | Recorded cost | Slowest call |
|---|---|---:|---:|---:|---:|---:|
| gemini-2.5-flash | CHANGE_IMPACT | 1 | 0 | 0 | $0.000000 | 401 ms |
| gemini-3.1-flash-lite | CHANGE_IMPACT | 4 | 946 | 199 | $0.000534 | 1178 ms |
| gemini-3.1-flash-lite | RULE_PROPOSAL | 1 | 1282 | 325 | $0.000808 | 1095 ms |
| gemini-3.1-flash-lite | VERIFIER | 1 | 534 | 30 | $0.000178 | 570 ms |
| **Total** | | 7 | 2762 | 554 | $0.001520 | |

- The four `gemini-3.1-flash-lite` change-impact calls are attempts 2 to 5:
  - attempt 2: 0 / 0 (the regional 404);
  - attempt 3: 199 / 51;
  - attempt 4: 368 / 75;
  - attempt 5: 379 / 73.
- The recorded cost uses the configured rates: 250 / 1500 micros per 1k tokens for flash-lite, and 300 / 2500 for the
  attempt 1 call, which had no tokens. It is not the bill.
- **Billing report, Vertex AI, 2026-12-12 and 2026-12-13:** _pending; the report lags by up to a day. The human or
  Claude adds it here._

**Step 10, Apply 3, AI off** (human: "Approve step 10", then "Approve the Apply 3 apply", 2026-12-13).
- Dev variables: `ai_proposals_enabled = false` and `ai_model_id = ""`. Also `ai_vertex_location = ""`, which was
  added after the plan was written and now goes back to the region. The rates stay at 250 and 1500; they are not
  used while AI is off.
- Plan `rgw5-ai-off.tfplan`, targeted at the grant and the API: 0 to add, 1 to change, 1 to destroy.
  - Destroyed: `roles/aiplatform.user` for `comply-api@`.
  - Changed, `comply-api`:
    - `COMPLY_AI_PROPOSALS_ENABLED` `true` → `false`;
    - `COMPLY_AI_VERTEX_MODEL_ID` `gemini-3.1-flash-lite` → empty;
    - `COMPLY_AI_VERTEX_LOCATION` `global` → `us-central1`;
    - the known empty-`scaling` no-op.
  - Same image.
- Applied 14:41:55Z: `Apply complete! Resources: 0 added, 1 changed, 1 destroyed.`
- Check after the apply:
  - `comply-api-00011-s9m` serves 100 % of traffic, image `comply-api:26f40b9`;
  - `/readyz` and `/livez` both 200;
  - no member holds `roles/aiplatform.user` in `comply-dev-p5b`.

**Step 11, readback** (human: "yes run step 11 readback", 2026-12-13).
1. `web_check.py`: `checks=23 failed=- pass=True` (`p5b-results/web-check-20261213T144421Z.json`).
2. As `operator-reviewer`, `POST /v1/admin/catalog-drafts/b935750f-…/ai-proposals` answered **`404
   FEATURE_DISABLED`**. A one-off scratch script using `common.http` printed only the status and code. No model was
   called.
3. A new targeted plan with the same variables shows `Plan: 0 to add, 1 to change, 0 to destroy`, **not** `No
   changes.` The only difference is the known empty-`scaling` block on `comply-api`
   (`manual_instance_count`/`min_instance_count` `0 -> null`). Every plan since P5b has shown it, and applying it
   changes nothing. So there is no AI or image drift. Finding for §15: the `scaling` drift keeps "No changes."
   from being reachable; the module should declare the block, or ignore it, so the plan comes out clean.

**Step 12** (human: "Approve step 12 commit", 2026-12-13): this section was committed as da33e04.

Summary of the dev deploy:
- Commits deployed:
  - `707e38f`: Apply 1;
  - `d26b7da`: Apply 2c;
  - `139826f`: Apply 2d;
  - `26f40b9`: Apply 2e, and still running after Apply 3.
- Image digests: the table in Step 1 and the four API digests above. comply-web stays `sha256:50bd8314…3af8e7`.
- Plans and applies, all targeted:

  | Apply | Add / change / destroy | What changed |
  |---|---|---|
  | 1 | 4 / 2 / 0 | the `web` account, its grant, the AI API and `comply-web`; the API and the bootstrap job updated |
  | 2 (AI on) | 1 / 1 / 0 | the grant; the API's flag and model |
  | 2b to 2e | 0 / 1 / 0 each | the API only: the model, then the location and rates, then two images |
  | 3 (AI off) | 0 / 1 / 1 | the grant destroyed; the API's flag, model and location |

- `web_uri`: `https://comply-web-650691875189.us-central1.run.app`.
- `web_check.py`: `checks=23 failed=- pass=True` on 2026-12-12 (Step 5) and on 2026-12-13 (Step 11).
- V13: `Successfully applied 1 migration … now at version v13` (Step 3).

## 10. The AI run and the review (RGW-OPS-01)

The details and every readback are in section 9, Steps 4 and 7 to 8.

- **Sample draft:** `sample|b935750f-411d-49b4-9f25-dc6e3ccc43cf|DRAFT_PARSED|1|1`. The locator is `ecfr:45/164/C/164.308(a)(1)(ii)(A)`, risk analysis.
- **`ai_run.py`:** the plan allowed one run. Five were made, each separately approved (section 13). The passing one, attempt 5, gave:
  `status=200 state=STAGED proposals=1 elapsed=2.7s pass=True`
  That was run `dd96c1d4-fef1-4922-8fbf-f9eb9bc1fb67`. Attempts 1 to 4 changed no draft state.
- **Decisions:** one proposal, `9bd38f94-a712-425a-8049-a708297a01dd`. It was **accepted** by `operator-reviewer` (`CATALOG_REVIEWER`) at 14:22:36Z, with no reason recorded; the UI asks for none on accept. None was rejected.
- **Draft state after each stage, read back as `operator-reviewer`:**

  | After | State | Version | By |
  |---|---|---:|---|
  | the run | `DRAFT_AI_PROPOSED` | 1 | `ai_run.py` as `operator-reviewer` |
  | validate (14:19:13Z, before the accept) | FAILED, `PROPOSAL_UNDECIDED` | 1 | `operator-reviewer` |
  | accept (14:22:36Z) | `DRAFT_AI_PROPOSED`, accepted 1 | 1 | `operator-reviewer` |
  | validate (14:25:24Z) | SUCCEEDED, no findings | - | `operator-reviewer` |
  | approve (14:25:47Z) | `HUMAN_APPROVED` | 3 | `operator-reviewer` |
  | publish (14:28:18Z) | `PUBLISHED` | 4 | `operator-publisher` (`CATALOG_PUBLISHER`) |

- **What the human saw and said:**
  - After sign-in, each operator saw the drafts page. `operator-publisher` saw the sample draft as Parsed, alongside four Published P5b drafts. There were no CSP errors.
  - "Approved draft" was reported before any approval was recorded. The readback showed one failed validation and no approval. The human then reported "Validated and approved the draft again", and the readback confirmed both.
  - The human reported "Published the draft as operator-publisher", and the readback confirmed it.
- **Token path (D14):** each operator signed in through comply-web, and the API accepted the token. `/v1/me` returned the expected roles, and every command recorded the operator's role.

## 11. Cost

- **`cost_table.py` table:** section 9, Step 9. 5 runs, 7 model calls, 2762 input and 554 output tokens (with thinking), recorded cost **$0.001520**.
- **Billing report, Vertex AI:** not yet available on 2026-12-13. The report lags by up to a day; the figure for 2026-12-12 and 2026-12-13 is to be added.
- **comply-web's cost assumptions (spec §7):**
  - scales to zero;
  - 128 MiB;
  - 1 CPU, only during requests;
  - at most 2 instances;
  - no database connections;
  - a few operator sessions a day.

  It serves only static files and `/config.json`. Its own billed cost was not measured.
- The recorded cost comes from the configured rates (250 and 1500 micros per 1k tokens for `gemini-3.1-flash-lite`'s global SKUs), not from the bill.

## 12. Read back

From section 9, Step 11, after Apply 3:
1. `web_check.py`: `checks=23 failed=- pass=True`.
2. `POST …/ai-proposals` on the sample draft as `operator-reviewer`: `404 FEATURE_DISABLED`.
3. A new targeted plan with the same variables: `0 to add, 1 to change, 0 to destroy`. The one change is the known empty-`scaling` no-op on `comply-api`, so it is not literally `No changes.` (section 15).

Also checked after Apply 3: no member holds `roles/aiplatform.user`, and the API's `/readyz` and `/livez` both return 200.

## 13. Plan deviations (human decisions)

Recorded in Task 7:

1. **Task 3 review, two Important findings.** Both were mandated by the plan. Human answer: "Fix both (Recommended)". f581c3d adds whole-number, non-negative validations on the two AI cost-rate variables, and descriptions on every new Terraform variable. As a result, `sensitive = true` on `firebase_api_key` in `env/dev` and `env/prod` sits after a blank line, so `terraform fmt` stays clean. Four `.tf` files therefore differ from the plan's code.
2. **Task 7, the test name.** The plan's name `RGWTF01_comply_webRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin` failed traceability rule 4: the description after the ID must be lowerCamel, with no underscore. Human answer: "Rename it (Recommended)". 6c570fa renames it to `RGWTF01_complyWebRunsAsItsOwnAccountWithoutSecretsScalesToZeroAndIsTheApisOnlyCorsOrigin` in `InfraPolicyTest` and in the plan (lines 1275 and 2934). No assertion changed (section 5).
3. **Task 7, the secret scan.** The committed-tree gitleaks scan found 3 `property-password-literal` matches (section 6), none on a line RGW-5 changed. Human answer: "Record as false positives (Recommended)". They are recorded in section 6 by path:line, SHA-256 prefix and length, with the reason each is not a credential. No allowlist or ignore entry was added.

Recorded in Task 8 (section 9 has the details):

4. **Step 1, "Approve RGW-5 task 8".** This was read as covering Step 1 only, because the plan gives each step its own approval. Every later step waited for its own words.
5. **Step 2, the lost scratchpad.** The dev variables file and the P5b config were rebuilt from the live project. Human: "Approve step 2 and you can rebuild the p5b-config.json and dev.tfvars".
6. **Targeted plans.** The untargeted plan also showed the drift P5b knew about (7 / 7 / 2), so each plan used `-target` for the expected resources, as P5b did. Each targeted plan was shown to the human before its apply.
7. **Health check.** The plan named `/v1/health`, which needs a token. `/readyz` and `/livez` were used instead.
8. **Step 4, the locator.** The human's first choice, `…164.308(a)(1)(ii)`, held 5 units, and the count guard refused it with nothing written. The human then chose `…164.308(a)(1)(ii)(A)`.
9. **Step 5, sign-in settings.** Human: "You can make the console changes". Claude made the two D13 changes through the APIs.
10. **Step 5, operator passwords.** They were not recoverable. The human chose to have a script generate and set new ones without displaying them (option A).
11. **The model and rates (D11).**
    - The human first chose "defaults", `gemini-2.5-flash` at 300 / 2500.
    - After its 404, the human chose `gemini-3.1-flash-lite`. Its rates come from the Cloud Billing catalog: 275 / 1650 regional, then 250 / 1500 global.
12. **Five AI runs instead of one.**
    - The plan allows one run and no retry without a new approval. Attempts 1 to 5 were each approved separately; attempt 4: "Yes"; attempt 5: "Yes run attempt 5".
    - No failed attempt was retried automatically.
    - Attempts 1 to 4 left the draft at `DRAFT_PARSED`, version 0.
13. **API code changed in Task 8.** D1 said the API's Java code would not change. Three fixes, each approved by the human and each written test first:
    - the global endpoint, with the new Terraform variable `ai_vertex_location` (d26b7da);
    - each stage prompt carries its schema, prompt v2 ("option A", 139826f);
    - a unit with no published body is `NEW`, change-impact v3 ("Yes", 26f40b9).

    Each fix was followed by an image rebuild and a targeted apply (2c, 2d, 2e). The OpenAPI contract and the migrations did not change.
14. **Step 10, `ai_vertex_location`.** Apply 3 also clears `ai_vertex_location`, which the plan does not name because it was added in Task 8. Human: "Approve step 10", then "Approve the Apply 3 apply".
15. **Step 11, the plan is not `No changes.`** The only difference is the known empty-`scaling` no-op (section 12). This is recorded as a finding, and nothing was applied for it.
16. **Step 12, the commit subject.** It became "Record the RGW-5 dev deploy, the AI runs and the two-operator review", because more than one run was made. Human: "Approve step 12 commit".

## 14. Gate build

- **Command:** `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-5 -Dcomply.gate=true`
- **Commit:** da33e04. The working tree also held this evidence file and the two row edits (A.24 and `platform/README.md`); this commit adds only those three files. No other Maven build was running.
- **Result:** BUILD SUCCESS, all 8 modules.
  - The traceability check ran with `-Dcomply.gate=true`, so every row due at RGW-5 is IMPLEMENTED and verified, RGW-TF-01 and RGW-OPS-01 included.
  - `TraceabilityIT`: Tests run: 1, Failures: 0, Errors: 0.
- **Finish time:** 2026-12-13T10:00:55-05:00 (started 09:46:44).
- **Total time:** 14:05 min.
- **Tests:** 874 run, 0 failures, 0 errors, 0 skipped.
  - Counted by summing the `<testsuite>` attributes in all 226 `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files.
  - Unit (surefire): 544. Integration (failsafe): 330.
  - That is Task 7's 870 plus the four Task 8 tests (section 2): `GCP07_…`, `AGT23_…` and the two `AGT12_…`.

  | Module | Unit | Integration |
  |---|---|---|
  | comply-core | 254 | - |
  | comply-adapters | 147 | 155 |
  | comply-observability | 10 | - |
  | comply-api | 28 | 129 |
  | comply-ingestion | 5 | 25 |
  | comply-scan-worker | 10 | 20 |
  | comply-traceability-check | 90 | 1 |

## 15. Still open

From the plan's list:
- Image signing: images are deployed by digest and not signed (D1).
- Prod deployment (spec §10): prod was validated only, never planned or applied.
- The `web-journey` CI job: missing `timeout-minutes`, curl `--max-time` and early exit (D16), and its first run, which happens when the branch is pushed.
- The sample draft is dev's current HIPAA ruleset (D9): one accepted rule for `ecfr:45/164/C/164.308(a)(1)(ii)(A)`, until a full HIPAA draft is published. From the final review:
  - the `rgw5-sample` run stays a HIPAA catalog member even after a later full publish, so dev evidence could quote a stale sample body if eCFR amends that unit;
  - the runbook's step 3 gives no way to find a locator with 1 to 4 units.
- reCAPTCHA: the question never arose. Both operators signed in through comply-web with no CSP violation, so the CSP was not changed (D13).
- The Vertex AI billing figure for 2026-12-12 and 2026-12-13 (section 11).

New findings from the dev deploy (section 9):
- **Gateway status:** `VertexModelGateway` maps any non-2xx reply to `MODEL_ERROR` without logging the HTTP status. The 404s were found only through Vertex AI metrics.
- **Model location:** this project can call only Gemini 3.x, and only through the `global` endpoint. When AI is turned on again, the API needs `ai_vertex_location = "global"`. The stack's default rates (300 / 2500) are for the retired `gemini-2.5-flash`.
- **Explanation prompt:** `explanation.v1` (the scan worker) still names its schema without giving its shape. That is the same gap prompt v2 closed for the agent stages, and no live call has shown it yet.
- **Empty runs:** a run that ends `STAGED` with zero proposals reads as success.
- **Review UI:**
  - the human believed the draft was approved after a validation had failed and before any approval was recorded;
  - an accept stores no reason.
- **Scaling drift:** the empty `scaling` block on `comply-api` keeps every plan from showing `No changes.`. The module should declare the block or ignore it.
- **P5b drift:** the untargeted dev plan still shows the drift P5b recorded:
  - the scheduler's `retry_config`;
  - the dashboard JSON;
  - the scan worker's `scaling`;
  - two Pub/Sub service-agent members;
  - the outbox age alert.
- **gitleaks:** not installed on the host. The Step 12 commit was checked with a pattern scan only.

RGW-4 items that D3 leaves open, carried as is:
- A publisher-only operator on `HUMAN_APPROVED` gets no note about reject (RGW-4 D2).
- Journey server diagnostics: the seeder `HttpClient` has no timeout, seed 500s are not logged, and `answer()` is called twice on a failed write.
- Journey `command()` setup results are not checked.
- The preflight RED proof covers only the allow-origin branch.
- The PostgreSQL port exposure and the test-jar placement of `ReviewJourneyServer`.
- The review-journey flake; its cause is unknown.

Deferred minors from the RGW-5 task reviews:
- the `.updated` notice class has no styles;
- no test checks that focus is kept when the reload notice appears;
- no test checks the drafts list's `scope` headers;
- the rest are listed in the ledger.

Every older carried item, as is, from `RGW-4-gate.md` section 12:
- the dot-segment IDs `.` and `..`;
- Accept is allowed when the unit's body is not stored;
- the nginx hashed-asset pattern;
- the lazy-chunk header test that scrapes `main-*.js`;
- the `review.spec.ts` race on `fakes.commands`;
- deferred minors from the RGW-3 task reviews;
- the items carried from RGW-2:
  - `/v1/me` is not in the OpenAPI contract;
  - the `ui-error.spec` fallbacks;
  - `ORIGIN_PATTERN`;
  - AuthService and guard unit tests;
  - no catch-all route for unknown hosts;
  - `05-comply-config.sh` is untested;
  - the RGWWEB01 CI substring checks;
  - the `web` CI job's first real run;
  - the base image's `50x.html`;
  - the accepted `npm audit` findings.

## 16. PROC-08

Approved by the human on 2026-12-13 ("approve PROC-08 for RGW-5"), on 0950c34.
