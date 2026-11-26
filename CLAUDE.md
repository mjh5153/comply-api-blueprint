# Comply — standing rules

Canonical design: `docs/superpowers/specs/2026-11-07-comply-crawler-normalizer-scan-design.md` (umbrella; governs) plus one per-phase spec in `docs/superpowers/specs/`. Canonical tasks: `docs/superpowers/plans/`. Progress ledgers: `.superpowers/sdd/<plan>/progress.md`. Do not restate those here; read the part you need.

## Workflow
- Superpowers, spec-driven: Gate A (spec) → Gate B (plan) → subagent-driven execution → phase gate with human approval (PROC-08). Stop at every gate; silence is not approval.
- At every gate, surface DEC-CRED: two leaked DB passwords remain in git history and must be rotated before the first deployment.
- PROC-04: never remove or loosen a test assertion. List every changed assertion in the phase's `docs/superpowers/evidence/<phase>-gate.md`.
- Requirement IDs: test method names start with the ID(s) without hyphens and carry one `@Tag` per ID; implementing code carries `@Implements` or a first-line `implements:` comment.

## Safety
- Never print or use credential values; refer to them by path:line, SHA-256 prefix and length. Never add the DEC-CRED credential to an allowlist or ignore file; new gitleaks allowlist entries need a human decision.
- No `terraform plan`/`apply`, no `gcloud`, no GCP auth, no cloud provisioning without approval.
- No live-authority crawling or network access in tests; never re-download sources.
- The Render prototype (root `pom.xml`, `src/`, `Dockerfile`, `render.yaml`, `docs/deploying-to-render.md`) is out of bounds. `.github/workflows/ci.yml` is append-only.

## Git
- Stage by explicit path. Never stage `infra/terraform/env/*/.terraform.lock.hcl` (user's uncommitted changes).
- No push unless asked. No destructive git, no bare `git stash`, no squash/rebase/amend.
- No `Co-Authored-By`, "Generated with" or other attribution lines in commits or PRs.

## Build (run from the worktree root; never `cd`)
- Full: `DOCKER_HOST=unix:///Users/mickeyjoelhess/.docker/run/docker.sock ./platform/mvnw -B -f platform/pom.xml clean verify -Dcomply.phase=<phase>`
- Gate: add `-Dcomply.gate=true`.
- Narrow first: `-pl <module> -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`; integration tests use `verify -Dit.test=<Class> -DskipTests=false -Dtest=none`. Run the full build once at the end of each task, not after every edit.

## Command guard quirks
- Bash commands with shell variables inside paths (`$B/...`) are refused; use literal paths.
- zsh: quote globs (`'--include=*.java'`) or they fail with "no matches found".
- Write temporary scripts to the session scratchpad, not the repo; run Python with `python3 -I`.
