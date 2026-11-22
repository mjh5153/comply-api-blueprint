# P0 discovery evidence (2026-11-07, updated 2026-11-21)

## PRE-03 — repository inventory read before design
Read: `AGENTS.md`, `Readme.md`, root `pom.xml`, `src/main/**`, `src/test/**` (23 tests), `.github/workflows/ci.yml`, `.github/copilot-instructions.md`, `Dockerfile`, `render.yaml`, `src/main/resources/application.properties`, `docs/`, and `git status` / `git log` at commit `0709258`.

## PRE-01 — plaintext database credential
Reported by location, SHA-256 prefix and length only. No value was printed or used.
- `.github/copilot-instructions.md:524` (prefix `42dd643193d2`, length 13): the exposed credential (DEC-CRED). Replaced with `${DB_PASSWORD}` in commit `49a79e6`.
- `Readme.md:213` (prefix `4da337632304`, length 13): a second real credential, found by the full-history gitleaks scan. Replaced with `<your-db-password>` in commit `49a79e6`.
- `src/main/resources/application.properties:13` (prefix `3a55a1b23f27`, length 6): the human decided on 2026-11-08 that it is not a secret. It is allow-listed in `platform/comply-traceability-check/src/test/resources/hygiene-allowlist.txt` and `.gitleaksignore`. The prototype file is unchanged (DEC-PROTO).

Both real credentials remain in git history and on GitHub. Their historical fingerprints are in `.gitleaksignore`. The human owns rotation, which they committed on 2026-11-21 to do before the first deployment to the environment, and any history purge (DEC-CRED). History-only findings in deleted files (`ANGULAR_INTEGRATION_GUIDE.md`, `SPRING_INTERVIEW_QUESTIONS.md`, `JavaDatabaseConnections.java`, `bootstrap.sh`) are recorded as historical. The human checks whether any were live.

Secret scanning: `RepositoryHygieneTest` (SEC-18) and `.gitleaks.toml`. The full-history scan of 92 commits was clean after these changes (run by the human on 2026-11-08).

Correction (2026-11-22, Task 17 review): the Task 2 history scan predates commit 49a79e6, the commit that introduced these changes, so it did not cover that commit or later ones. Later CI scans run on a fresh full-history checkout. Scans run from a worktree read 0 commits, because its `.git` file points outside the mounted directory.

## PRE-02 — arbitrary outbound URL inputs
The prototype accepts a caller-supplied URL and fetches it server-side (spec §2, §12). The read-only grep in Task 3 found these places:
- `src/main/java/.../controller/ComplyController.java:53-55`: `@RequestParam String apiEndpoint` on `/external-api/concurrent`, the only caller-controlled outbound URL.
- `src/main/java/.../service/impl/AsyncHttpServiceImpl.java:7, 16, 25, 26`: uses `java.net.http.HttpClient`.
- `src/main/java/.../service/impl/AsyncHttpServiceImpl.java:34, 51, 61`: builds requests with `HttpRequest.newBuilder(URI.create(...))`.

This is recorded as DEC-SSRF-RISK: the prototype stays live on Render, the human owns the risk, and the platform never reuses that code. The `ArchitectureTest` CUR-02 rules restrict `java.net.http`, `HttpURLConnection` and `URL` to `adapters.fetch` (Phase 2, allow-listed authority hosts only).

## DEC-SPEC — spec shape
One umbrella spec (`docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md`) plus a short spec per later phase.

## DEC-SSRF-RISK
See PRE-02.

## PROC-08 — approval gates
- Gate A (spec) was approved by the human on 2026-11-07 ("No, continue").
- Gate B (this plan) was approved by the human on 2026-11-08, choosing subagent-driven execution.
- Execution stops after every phase.

## DEC-COMMIT
On 2026-11-08 the human authorized local commits per task on the worktree branch. Nothing is pushed or merged without explicit human approval. Commit messages carry no co-author or "Generated with" trailers.
