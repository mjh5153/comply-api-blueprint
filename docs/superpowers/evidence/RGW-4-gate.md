# RGW-4 — Rule Governance Workbench publication journey and accessibility: evidence

- Spec: `docs/superpowers/specs/2026-12-05-rgw-rule-governance-workbench-design.md` (Gate A, a8218ea)
- Plan: `docs/superpowers/plans/2026-12-06-rgw-4-publication-and-accessibility.md` (Gate B, recorded at 1c38ec8)
- Branch: `worktree-comply-crawler-normalizer-scan`. Nothing was pushed, planned, applied or deployed.

## 1. Commits

| Task | Commit | Subject |
|---|---|---|
| Gate B record | 1c38ec8 | Record Gate B approval of the RGW-4 publication and accessibility plan |
| 1 | ead8003 | Add the draft commands to ComplyApi and show unknown codes as themselves |
| 2 | e8a0ca6 | Decide which draft commands to offer and send them one at a time, reading the draft again after each |
| 3 | 6cff0e7 | Validate, approve, reject and publish drafts from the draft page, with confirmation for reject and publish |
| 4 | 5a20ad0 | Keep keyboard focus and shortcuts inside what the operator is using, and explain the reviewer role |
| 5 | cef44eb | Add a local journey API on Testcontainers with a scripted model and a seed endpoint |
| 5 (fix) | 3b0b337 | Bind the journey API's management port to 127.0.0.1 too |
| 6 | ff2d81c | Run the review journey against the real API with an axe scan of each screen, locally and in CI |
| 6 (fix) | f81dd8a | Test the API's CORS preflight directly, since routed pages never send it |
| Final-review fixes | ec8f075 | Announce what a confirmation will do, and settle the final-review gaps before the RGW-4 gate |
| 7 | (this commit) | Record the RGW-4 publication and accessibility gate evidence |

Every task had a per-task review. The whole-branch review (opus, 1c38ec8..f81dd8a) found one Important issue and several Minor ones; the human approved the fix and all recommended minors, and a scoped re-review of ec8f075 approved it (section 5, deviation 3 and 4).

## 2. What is now verified locally

Requirement IDs RGW-UX-04 and RGW-UX-05 are `P` rows (section A.24), now marked IMPLEMENTED. Unit test titles are exact.

| Requirement | Component | Proof |
|---|---|---|
| RGW-UX-04 | `core/api/comply-api.spec.ts` | `RGWUX04 sends validate, approve and publish with no body and draft reject with only the reason` |
| RGW-UX-04 | `shared/ui/labels.spec.ts` | `RGWUX04 names known codes in words`, `RGWUX04 shows a code this release does not know as the code itself`, `RGWUX04 names both proposal and draft reject reasons`, `RGWUX04 names a verifier finding and shows an unknown one as its code` |
| RGW-UX-04 | `features/proposals/review-store.spec.ts` | `RGWUX04 names a state this release does not know by its code after a conflict` |
| RGW-UX-04 | `features/drafts/draft-actions.spec.ts` | `RGWUX04 offers a reviewer validate, approve and reject only in the states that allow them`, `RGWUX04 offers a publisher only publish, and only once the draft is approved`, `RGWUX04 does not offer publish to the operator who approved the draft, and says why`, `RGWUX04 offers nothing on a closed draft or without a session`, `RGWUX04 shows no command and no role note before the session answers` |
| RGW-UX-04 | `features/drafts/publication-store.spec.ts` | `RGWUX04 shows nothing as done until the server answers, then reads the draft again`, `RGWUX04 shows the findings when the draft does not pass validation`, `RGWUX04 names the state the server holds after a conflict`, `RGWUX04 explains separation of duties when the approver tries to publish`, `RGWUX04 rejects with only the reason and approves with no body`, `RGWUX04 sends one command at a time`, `RGWUX04 ignores a late answer once another draft has been opened` |
| RGW-UX-04 | `features/drafts/draft-page.spec.ts` | `RGWUX04 offers a reviewer validate and reject on a parsed draft, and shows the result with focus`, `RGWUX04 lists validation findings in words with their codes`, `RGWUX04 publishes only after the operator confirms in a dialog that names the draft`, `RGWUX04 rejects a draft only after a confirmation that names the reason`, `RGWUX04 does not offer publish to the approver and says a different operator must publish`, `RGWUX04 reloads and names the state after a conflict` |
| RGW-UX-04 | `features/proposals/workbench-page.spec.ts` | `RGWUX04 tells an operator without the reviewer role which role deciding needs` |
| RGW-UX-04 | `shared/ui/confirm-dialog.spec.ts` | `RGWUX04 RGWUX05 names the item and the consequence, with Cancel first`, `RGWUX04 closes with true only from the confirming button` |
| RGW-UX-04 | Journey (real API on Testcontainers), `web/e2e-journey/journey.spec.ts` | `RGWUX04 RGWUX05 two operators take a draft from AI proposal to published by keyboard alone, with no axe violations`; `RGWUX04 a proposal another reviewer decided meanwhile reloads and names its state`; `RGWUX04 a draft another operator changed meanwhile reloads and names its state`; `RGWUX04 the approver cannot publish: the page says why and the API refuses it` (the approver's direct `POST .../publish` gets `403 SEPARATION_OF_DUTIES`); `RGWUX04 RGWUX05 a reviewer rejects a draft by keyboard after a confirmation that names the reason`; `RGWUX04 the API answers the browser's CORS preflight for the web origin and refuses any other` |
| RGW-UX-05 | `app.spec.ts` | `RGWUX05 leaves focus alone on the first page the app opens`, `RGWUX05 moves focus to main after a navigation that lost it, so the keyboard continues in the new page`, `RGWUX05 does not take focus from an element that still has it after a navigation` |
| RGW-UX-05 | `features/proposals/queue-page.spec.ts` | `RGWUX05 moves between proposals with j and k while a proposal has focus, stopping at the ends`, `RGWUX05 j and k do nothing while focus is outside the list` |
| RGW-UX-05 | `features/proposals/workbench-page.spec.ts` | `RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint`, `RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading` |
| RGW-UX-05 | `shared/ui/confirm-dialog.spec.ts` | `RGWUX04 RGWUX05 names the item and the consequence, with Cancel first`, `RGWUX05 describes the dialog by the paragraph that holds the consequence` |
| RGW-UX-05 | Journey, axe | tests 1, 5 and 6 above and `RGWUX05 the sign-in page and the drafts list have no axe violations`: 13 `expectNoAxeViolations` scans (section 8). Task 6 proof that a violation fails the test: with the `.counts a` target-size rule removed from `drafts.scss`, `-g "keyboard alone"` FAILED at `journey.ts:90` with `target-size: li:nth-child(1) > a, li:nth-child(2) > a, li:nth-child(3) > a, li:nth-child(4) > a`; rule restored, `git diff --exit-code` on `drafts.scss` exit 0, and the test passed (1 passed, 24.2s) |

RGW-3 carry items, which test closes each:

| RGW-3 item | Closed by |
|---|---|
| `j`/`k` could not be turned off (WCAG 2.1.4) | `RGWUX05 j and k do nothing while focus is outside the list`; the fake Playwright journey presses `j` on a filter link and it stays focused |
| Focus falls to `<body>` after a link that leaves its page | `RGWUX05 moves focus to main after a navigation that lost it, ...`; journey test 1 asserts `main` is focused |
| Focus after "Next proposal" | `RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading`; `review.spec.ts` asserts the heading is focused |
| Disabled Accept leaves the tab order | `RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint`; `review.spec.ts` |
| Reviewer role not named | `RGWUX04 tells an operator without the reviewer role which role deciding needs`; the fake journey shows the role note |
| Unknown status or state shows "undefined" | `RGWUX04 names a state this release does not know by its code after a conflict`, `RGWUX04 shows a code this release does not know as the code itself` |
| Own unit chosen by position | `RGWUX02 names the proposal's own unit by its locator, not by its position` |
| No "Back to the draft" link at the end of the queue | `review.spec.ts` asserts the link with its `href`; journey test 1 follows it by keyboard |
| D5 reset of the Accept guard and reason untested | `RGWUX03 RGWUX05 moving to another proposal resets the accept guard and the reason and focuses the heading` |
| Queue silent when the draft cannot be read | `RGWUX01 still lists the proposals and says why when the draft cannot be read` |
| axe scan deferred | The journey scans (section 8) |

Unit: 82 tests in 19 files (RGW-3: 46 in 12). Playwright against the fakes: 18 tests (headers 7, review 5, sign-in 6). Journey: 7 tests.

## 3. Bundle

`npm --prefix web run build` at ec8f075 (no budget warning at the 700 kB limit):

| Chunk | Raw | Transfer |
|---|---|---|
| main-T4DTSR5O.js (main) | 607.48 kB | 143.05 kB |
| styles-CRJGY4F6.css | 8.58 kB | 1.32 kB |
| **Initial total** | **616.06 kB** | **144.37 kB** |
| draft-page (lazy) | 90.11 kB | 20.90 kB |
| unnamed lazy chunk (Material dialog and shared code) | 26.51 kB | 5.36 kB |
| workbench-page (lazy) | 18.29 kB | 5.65 kB |
| queue-page (lazy) | 6.85 kB | 2.65 kB |
| drafts-page (lazy) | 3.42 kB | 1.42 kB |
| two small unnamed lazy chunks | 2.21 kB, 717 B | 824 B, 717 B |

RGW-3 initial total was 599.77 kB (main 591.19 kB). The lazy chunk split changed with the new draft page (draft-page 4.23 kB to 90.11 kB, workbench-page 41.92 kB to 18.29 kB); the raw sizes above are from this build.

## 4. Gaps closed

- Operators validate, approve, reject and publish drafts in the UI. Publish and draft reject need a confirming click on a dialog that names the draft and the consequence, and describes itself by that consequence (`aria-describedby`).
- Separation of duties is explained before the operator tries: the approver is told "You approved this draft. A different operator must publish it." and is not offered publish. The server still refuses: the journey's direct `POST .../publish` by the approver gets `403 SEPARATION_OF_DUTIES`.
- Unknown codes (draft state, proposal status, validation finding, proposal finding) show as themselves, never "undefined".
- The journey passes axe and works by keyboard alone (after sign-in, which is mocked), against the real API on Testcontainers.
- RGW-3 "Still open" items tagged RGW-4, one line each:
  - single-key shortcut that could not be turned off: `j`/`k` act only on a focused row;
  - focus after "Next proposal": the heading takes focus;
  - disabled Accept and its hint: Accept is focusable with `aria-disabled` and `aria-describedby`;
  - reviewer role not named: the workbench and the draft page name the role;
  - the "undefined" conflict message: unknown codes show as themselves;
  - own unit chosen by position: chosen by locator;
  - the missing "Back to the draft" link: added, and tested;
  - the D5 reset: now tested;
  - the axe scan: 13 scans, zero violations.

## 5. Gate B decisions applied

Approved by the human on 2026-12-06 with the words "Approve gate b and build subagent-driven", on b5d1996, with D1–D12 as written; recorded at 1c38ec8.

- **D1: scope.** Draft validate, approve, reject and publish on the draft page; confirmation dialogs; separation-of-duties explanation; label fallbacks; the RGW-3 items tagged RGW-4; the real-API journey with axe; an appended CI job. Everything in the cloud is RGW-5. The server, OpenAPI and Java production code do not change (`api:check` passes).
- **D2: which commands are offered.** `draftActions` mirrors the server only to decide what to show: reviewer validates `DRAFT_PARSED`/`DRAFT_AI_PROPOSED`, approves `VALIDATED`, rejects any open state; publisher publishes `HUMAN_APPROVED` unless they approved it; notes explain the rest. Reject reasons are radios with none checked.
- **D3: results and conflicts.** One command at a time, no optimistic state, the draft read again after every command, late answers dropped; "Draft validated/approved/published/rejected."; a failed validation lists findings in words with codes; a conflict names the state now held; `403 SEPARATION_OF_DUTIES` shows "A different operator must publish this draft."
- **D4: confirmation dialogs.** Publish and draft reject, `role="alertdialog"`, Cancel first and focused, Escape cancels and sends nothing, focus returns to the opener.
- **D5: label fallbacks.** An unknown code is shown as the code itself.
- **D6: RGW-3 accessibility items.** `j`/`k` only on a focused row; Accept focusable while disabled; focus to the heading after another proposal and to `main` after a lost link; 24px target size on count links; role note; own unit by locator; link back to the draft; queue alert.
- **D7: real-API journey.** `ReviewJourneyServer` in comply-api test sources, started only by the `comply-journey` profile, with a seed endpoint on 127.0.0.1:8093 and the API on 127.0.0.1:8092; a scripted model, no Vertex call; the API does not verify a Firebase token here.
- **D8: axe.** `@axe-core/playwright` 4.14.1 with the tags `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`, over the whole page.
- **D9: CI.** A `web-journey` job appended to `ci.yml`; only added lines (64 insertions, 0 removals against 3b0b337 and 1c38ec8).
- **D10: test layers.** New unit tests for the shell, `draftActions`, `PublicationStore`, `DraftPage`, `ConfirmDialog`, `QueuePage` and the labels; the drafts list stays Playwright-only.
- **D11: PROC-04 changed assertions.** Listed in section 7.
- **D12: commits.** Local commits per task on this branch.

## 6. Plan deviations (human decisions)

1. **Task 5, management address.** `management.server.address` does not inherit `server.address`, so the plan's `--COMPLY_MANAGEMENT_PORT=0` started the actuator on every interface. The fix, 3b0b337, adds `--management.server.address=127.0.0.1`. Human answer: "Restrict to localhost (Recommended)".
2. **Task 6, the 7th journey test.** Any `page.route` on the API origin makes Playwright 1.65.2 answer Chromium's CORS preflights itself, so the browser journey never exercises the API's OPTIONS handling. The plan's claim (line 77) that "the served CSP and the API's CORS preflight are both real" holds for the CSP and for the real requests' `Access-Control-Allow-Origin`, but not for the preflight. f81dd8a adds `RGWUX04 the API answers the browser's CORS preflight for the web origin and refuses any other`, which sends OPTIONS straight from Node, and corrects the `journey.ts` comment. Human answer: "Add a direct preflight test (Recommended)".
3. **Final review I1 (plan-mandated).** The confirm dialog had no accessible description. ec8f075 adds `aria-describedby` pointing at the consequence text, and journey `toHaveAccessibleDescription` checks. RED proof: with it removed, journey tests 1 and 5 failed with received `""`. Human answer: "Fix it (Recommended)".
4. **Final review minors.** Human answer: "All recommended (Recommended)". ec8f075 contains:
   - M1: `draftActions` offers no command and no role note while `/v1/me` has not answered (a plan change);
   - M6: the journey web container publishes on `127.0.0.1:8082` only, not on every interface (a plan change);
   - M2: unknown proposal finding codes show as themselves (`proposalFindingLabel`);
   - M3: two more axe scans, in the VALIDATED state and on the workbench decided screen;
   - M4: Tab and Shift+Tab stay inside the dialog;
   - T2: a test that a late command answer after `open()` of another draft changes nothing.

## 7. PROC-04: changed assertions

No assertion was removed or loosened. Checked with `git diff 1c38ec8 ec8f075 -- 'web/**/*.spec.ts' web/e2e web/e2e-journey`: the removed lines containing `expect` are exactly the four below, plus the moved lines of the `fakes.ts` split. Task 4 list, verbatim from `task-4-report.md`:

1. review.spec.ts: `-  expect(fakes.commands).toEqual([` becomes `await expect.poll(() => fakes.commands).toEqual([` with the same three commands. Listed in the brief (poll fix).
2. review.spec.ts: `-  expect(fakes.commands).toHaveLength(1);` becomes `await expect.poll(...).toHaveLength(1)`. Listed.
3. workbench-page.spec.ts: `-    expect(button('Accept proposal')?.disabled).toBe(true);` becomes `expect(acceptDisabled()).toBe(true)`. Listed.
4. workbench-page.spec.ts: `-    expect(button('Accept proposal')?.disabled).toBe(false);` becomes `expect(acceptDisabled()).toBe(false)`. Listed.

All four are in the brief's list (D11). No other `expect` line was removed. The first `j` check in the review journey was changed by adding lines (focus the filter link, press `j`, the filter link stays focused; focus row 0 directly); no `-` line for it (D11).

Other findings:

- `web/e2e/review.spec.ts:29-30` (`rows.nth(0).focus()` then `toBeFocused()`) cannot fail. It is plan-mandated D11, and the real check is the line before it (the filter link stays focused after `j`) together with the `j`/`k` moves that follow. (The final review cited lines 131-132; in the file as committed the pair is at lines 29-30.)
- Fix wave (ec8f075): no existing assertion was changed. The only changed existing test lines are two import lines and one `ariaDescribedBy` option in the `open()` helper of `confirm-dialog.spec.ts`.
- Task 6: `installIdentityFakes` was split out of `web/e2e/fakes.ts` with no assertion removed (0 removed lines containing `expect`; the removed lines are the function head and moved declarations).
- Test-code changes that are not assertions: the title `RGWUX02 keeps accept disabled until the source text is opened` became `RGWUX02 RGWUX05 keeps accept disabled until the source text is opened, focusable with its hint`; the `render()` helper in `workbench-page.spec.ts` gained an `answer` parameter whose default is the old value.
- Tasks 1 to 3: additions only.

## 8. Security pass

Spec §8 check, run on 2026-12-06 against the tree at ec8f075.

| Check | Result | Where |
|---|---|---|
| Untrusted text | Pass | `grep -rn 'innerHTML\|outerHTML\|bypassSecurityTrust\|insertAdjacentHTML\|document.write' web/src` prints nothing. `lint:rules`: "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." Finding codes and dialog text are shown by interpolation; the dialog's title names the source ID from the server as text |
| No external links | Pass | `grep -rn 'http' web/src/app/features web/src/app/shared` prints only `@angular/common/http` imports and the `https://api.example.test` constants in spec files; no template holds a URL. The four templates with links (`queue-page.html`, `workbench-page.html`, `drafts-page.html`, `draft-page.html`) use `routerLink`; the only `href` in app code is the skip link `#main` in `app.html` |
| Commands | Pass | Validate, approve and publish send no body; draft reject sends only `{reason}` (`RGWUX04 sends validate, approve and publish with no body and draft reject with only the reason`, `RGWUX04 rejects with only the reason and approves with no body`). Commands use the draft ID from the server's response, not the URL. One at a time (`RGWUX04 sends one command at a time`). The app does not retry a command; the RGW-3 note on the interceptor's single retry after a 401 still applies. Publish and draft reject need a click on the dialog's second button; Enter or Escape on open does not confirm (journey test 1: Escape cancels and sends nothing) |
| Separation of duties | Pass | The client hides publish from the approver; the journey's direct `POST .../publish` by the approver gets `403 SEPARATION_OF_DUTIES` |
| Session and token handling | Pass, unchanged from RGW-3 | `grep -rn 'localStorage\|sessionStorage\|indexedDB\|document.cookie\|console\.' web/src` prints only the doc comment at `web/src/app/core/auth/firebase-identity-client.ts:9` |
| CSP | Pass | `grep -rn "unsafe-" web/nginx web/src` prints the same two lines as at RGW-3: `web/nginx/default.conf.template:26` (a comment) and `web/src/app/core/config/app-config.spec.ts:13` (the fixture that proves such a value is refused). The dialog adds no inline style the CSP refuses: the journey ran under the served CSP |
| Journey API | Pass, with two open findings below | `ReviewJourneyServer` is in test sources, runs only under `-Pcomply-journey`, and allows only the origin `http://localhost:8082` (Task 5 curl preflights: 200 with that origin, 403 for `http://localhost:9999`; and journey test 7). All three listeners are on 127.0.0.1 (Task 5 `lsof -p` after 3b0b337: 8092, 8093 and the ephemeral management port). The web container is on `127.0.0.1:8082` (ec8f075; `docker port` showed `8080/tcp -> 127.0.0.1:8082`). The test bearers exist only under the `test` profile |
| CI job | Pass | `web-journey`: `permissions: contents: read`, no secrets, no push, no deploy step; `actions/checkout@v4`, `setup-java@v4`, `setup-node@v4`, `upload-artifact@v4`, the same majors as the existing jobs; the file diff is added lines only |
| Dependencies | Pass, equal to RGW-3 | `git diff e061b43 -- web/package.json` shows only the `e2e:journey` script and the `@axe-core/playwright` line. `git diff e061b43 -- web/package-lock.json` is 27 insertions, 0 deletions: the root `devDependencies` line, `node_modules/@axe-core/playwright` and `node_modules/axe-core`, both 4.14.1 (MPL-2.0, dev only). `npm --prefix web audit`: 9 vulnerabilities (6 high, 3 critical), equal to RGW-3. `npm --prefix web audit --omit=dev`: 4 high (all through firebase), equal to RGW-3. No new finding |
| Secret scan | Pass | The committed `web`, `.github`, `ReviewJourneyServer.java`, `platform/comply-api/pom.xml` and `.gitleaks.toml` at HEAD were exported with `git archive` and scanned with gitleaks v8.28.0 (`dir .` from `-w /repo`, `--config /repo/.gitleaks.toml --redact --exit-code 1`, the RGW-3 method): `scanned ~323706 bytes (323.71 KB) in 684ms`, `no leaks found`, exit 0. No allowlist or ignore entry was added |

Open findings (not fixed; recorded for a human decision):

- **PostgreSQL exposure.** The Testcontainers PostgreSQL port, with fixture logins, is published on every interface by default. This is true for every integration test and for the journey server while it runs.
- **Test-jar placement.** `ReviewJourneyServer` is in test sources, but it lands in the comply-api test-jar. The plan's rule "not in any packaged jar" does not hold. Verified with `unzip -l` on the built test-jar (section 10).

## 9. Accessibility pass

| Item | Result |
|---|---|
| axe | Pass. 13 `expectNoAxeViolations` scans in the journey, each with zero violations. Test 1 (9 scans): draft page (AI proposed), proposal queue, workbench with the source closed, workbench with the source open, workbench with the proposal decided (end of queue), draft page VALIDATED, draft page HUMAN_APPROVED (approver), the publish dialog open (publisher), the draft page PUBLISHED. Test 5 (2): the reject dialog open, the draft page REJECTED. Test 6 (2): the sign-in page, the drafts list. Tags `wcag2a`, `wcag2aa`, `wcag21a`, `wcag21aa`, `wcag22aa`. Task 6 proof that a `target-size` violation fails the test is in section 2. The scan found the real `target-size` issue in the spike (count links under 24px), fixed in `drafts.scss` |
| Keyboard alone | Pass. Journey test 1 goes from the draft page through the queue, the workbench (source, Accept), back to the draft, validate, approve and publish (with the dialog, Escape, Tab wrap, Shift+Tab) with `Tab`, `Enter`, `Shift+Tab` and `Escape` only; test 5 rejects a draft with `Tab`, `Space` and `Enter`. The claim covers everything after sign-in; sign-in itself is mocked with clicks |
| Focus | Pass. After each command focus is on `.result`; after a link that leaves its page focus is on `main`; after "Next proposal to review" focus is on the heading; the dialog opens on Cancel, Tab and Shift+Tab stay inside it, and focus returns to its opener on Escape |
| Dialog description | Pass. The dialog has an accessible description from its consequence paragraph (`toHaveAccessibleDescription` in journey tests 1 and 5; unit test `RGWUX05 describes the dialog by the paragraph that holds the consequence`) |
| Shortcuts | Pass. `j`/`k` act only on a focused row (WCAG 2.1.4); there is no single-key command |
| Disabled controls | Pass. Accept is focusable with `aria-disabled` and its hint; "Reject draft…" is disabled until a reason is chosen |
| Manual items, as at RGW-3 | Pass. Every table has a caption and `scope="col"` headers; the reason groups have a legend; errors use `role="alert"`; `grep -rn 'outline' web/src` finds only `appearance="outline"` on the two sign-in form fields; `npm --prefix web run lint` (with `templateAccessibility`) is clean |
| Not covered | A screen-reader run. To check by hand: whether the "Sending…" status and the focused result are announced twice; whether the dialog reads its description on open; the workbench role note that shows before `/v1/me` answers. Also not covered: a contrast check by hand |

## 10. Web checks

From a clean `npm --prefix web ci`, from the worktree root, on 2026-12-06 at ec8f075:

| Command | Result |
|---|---|
| `npm --prefix web ci` | installed; allow-scripts warning only |
| `npm --prefix web run api:check` | "Generated API types match admin-catalog.yaml." |
| `npm --prefix web run lint` | "All files pass linting." |
| `npm --prefix web run lint:rules` | "Lint rules reject all 9 raw-HTML sinks in lint-fixtures." |
| `npm --prefix web test` | Test Files 19 passed (19); Tests 82 passed (82) |
| `npm --prefix web run build` | initial total 616.06 kB raw (main 607.48 kB, styles 8.58 kB), 144.37 kB transfer; no budget warning |
| `npm --prefix web run e2e:image` | image `comply-web:e2e` built |
| `npm --prefix web run e2e` | 18 passed (25.2s) |
| `npm --prefix web run e2e:journey`, run 1 (journey API started with the `comply-journey` profile; `/health` printed `{}`) | 7 passed (41.2s) |
| `npm --prefix web run e2e:journey`, run 2 (same API, same image) | 7 passed (40.9s) |

The two runs on one API check the one intermittent `toBeVisible` failure seen during the fix wave on a reused API (it passed on rerun and its cause was not found): both passed 7/7, so it did not recur. The API was stopped afterwards (`pkill -f Pcomply-journey`; `pgrep -fl Pcomply-journey` and `pgrep -fl maven` printed nothing).

Task 5 server checks (cef44eb, 3b0b337): `/health` on 8093 printed `{}`; two `POST /drafts` seeds gave different draft IDs; the preflight for `http://localhost:8082` gave 200 with `Access-Control-Allow-Origin: http://localhost:8082`, and for `http://localhost:9999` gave 403 with no allow-origin; `lsof -nP -a -p <pid> -iTCP -sTCP:LISTEN` showed 8092, 8093 and the management port all on 127.0.0.1; after stopping, nothing was left listening.

## 11. Gate build

- Command: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=RGW-4 -Dcomply.gate=true`
- Commit: ec8f075, plus this evidence file and the two row edits (A.24 and `platform/README.md`) in the working tree; this commit adds only those three files. No other Maven build and no journey API was running (`pgrep -fl Pcomply-journey` and `pgrep -fl maven` printed nothing before the build).
- Result: BUILD SUCCESS (all 8 modules; the traceability check ran with `-Dcomply.gate=true`, so every row due at RGW-4 is verified: P0..P5a, RGW-1 to RGW-4; P5b and RGW-5 rows are pending). `comply-traceability-check` failsafe: Tests run: 1, Failures: 0, Errors: 0.
- Finish time: 2026-12-06T21:57:52-05:00 (started 21:46:26).
- Total time: 11:22 min.
- Tests: 866 run, 0 failures, 0 errors, 0 skipped. Counted by summing the `tests`, `failures`, `errors` and `skipped` attributes of the `<testsuite>` element in all 225 `platform/*/target/{surefire,failsafe}-reports/TEST-*.xml` files. Unit (surefire) 538, integration (failsafe) 328. The count equals the RGW-3 gate (866): this plan adds no Java test.

  | Module | Unit | Integration |
  |---|---|---|
  | comply-core | 253 | - |
  | comply-adapters | 144 | 153 |
  | comply-observability | 10 | - |
  | comply-api | 28 | 129 |
  | comply-ingestion | 5 | 25 |
  | comply-scan-worker | 10 | 20 |
  | comply-traceability-check | 88 | 1 |

- Test-jar: `unzip -l platform/comply-api/target/comply-api-0.1.0-SNAPSHOT-tests.jar` lists `13309  12-06-2026 21:50   io/github/mjh5153/comply/runtime/api/ReviewJourneyServer.class`. The class is in the test-jar and not in the main jar (`unzip -l platform/comply-api/target/comply-api-0.1.0-SNAPSHOT.jar | grep -c ReviewJourney` printed 0). This contradicts the plan's rule "not in any packaged jar" (open finding, section 8).

## 12. Still open

Carried from RGW-5 scope:

- `comply-web` Terraform, `COMPLY_WEB_ORIGINS`, image registry and signing, the dev deploy and the one dev AI run (RGW-5, each separately approved).
- RGW-5 hardening: a tab left open across a deploy; reCAPTCHA hosts in the CSP if Identity Platform enforces it.
- The journey does not verify a Firebase token (D7); the RGW-5 dev deploy does.
- The `web-journey` CI job has not run yet; it first runs when the branch is pushed. Its readiness loop has no curl `--max-time` and no early-exit detection of the Maven process, and the job has no `timeout-minutes` or stop step.

From the RGW-4 reviews:

- The workbench role note shows before `/v1/me` answers.
- `skip(1)` in the shell counts a failed first navigation, so the next navigation's focus handling is skipped.
- Reject has no hint while disabled.
- The focused `h1` ("Review proposal") does not name the proposal.
- The drafts list has no unit test; Playwright covers it.
- A failed re-read after a successful command shows the success beside a stale draft (the server's 409 protects).
- A publisher-only operator on `HUMAN_APPROVED` gets no note about reject (plan-mandated D2).
- Some `draftActions` cases use `toMatchObject`, so publish and the notes are not pinned in them.
- The dialog options (role, autoFocus, restoreFocus) are not unit-asserted and the reject Cancel path is not tested (the journey covers publish).
- Draft command buttons lose focus while busy (native `disabled`), unlike Accept.
- Journey server diagnostics: the seeder `HttpClient` has no timeout; seed 500s are not logged; `answer()` is called twice on a failed write.
- Journey `command()` setup results are unchecked.
- `web/.gitignore` no longer ignores `/coverage` and `/out-tsc` (plan-mandated).
- The I1 unit test helper passes `ariaDescribedBy` itself, so only the journey catches a removal in `draft-page.ts`.
- The preflight RED proof covers only the allow-origin branch, and the test checks allow-methods and allow-headers by substring.
- The PostgreSQL port exposure and the test-jar placement of `ReviewJourneyServer` (section 8).
- A review-journey flake seen once during the fix wave did not recur in two runs here (section 10); the cause remains unknown.

Every other RGW-3 "Still open" item not closed here is carried unchanged: the dot-segment IDs `.` and `..`; Accept allowed when the unit's body is not stored; the nginx hashed-asset pattern; the lazy-chunk header test scraping `main-*.js`; the `review.spec.ts` race on `fakes.commands` (now polled); deferred minors from the RGW-3 task reviews; and the items carried from RGW-2 (`/v1/me` not in OpenAPI, `ui-error.spec` fallbacks, `ORIGIN_PATTERN`, AuthService and guard unit tests, no catch-all route for unknown hosts, `05-comply-config.sh` untested, the RGWWEB01 CI substring checks, the `web` CI job first real run, the base image `50x.html`, and the accepted `npm audit` findings).

## 13. PROC-08

Pending human approval.
