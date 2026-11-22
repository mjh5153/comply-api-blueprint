# ADR-002: Two-module core/adapters split

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: ARCH-03, ARCH-07, ARCH-01, ARCH-02, ARCH-26, DEC-PLAN-FIXES

## Context
ARCH-03 asks for the smallest Maven structure that still enforces deployable and dependency boundaries. ARCH-07 says `comply-adapters` is split only when a measured dependency, build-time or ownership problem appears.

## Options
1. One module per technology (persistence, AI, observability, fetch). ARCH-26 rules this out.
2. `comply-core` (pure Java) plus a single `comply-adapters`, three runtime roots and a checker module.
3. A single module, with boundaries enforced only by ArchUnit.

## Decision
Option 2. Maven enforces core → nothing and adapters → core. ArchUnit enforces package rules inside modules. Persistence uses Spring JDBC `JdbcClient` with explicit SQL instead of JPA, so RLS context, insert-only tables and compare-and-set updates stay visible in code (DEC-PLAN-FIXES).

## Split trigger (ARCH-07)
Split `comply-adapters` only when one of these is measured and recorded in a new ADR:
- adapter build time exceeds 3 minutes in CI;
- a runtime image pulls in a dependency it never uses, and that dependency is larger than 20 MB;
- two teams own different adapters.

## Consequences
Every runtime carries all adapter classes. ArchUnit, not Maven, prevents a runtime from using another runtime's packages.

ArchUnit (`ArchitectureTest` in `comply-traceability-check`) imports the runtimes' plain jars. Each runtime's Spring Boot repackage execution therefore uses the `exec` classifier, so the plain jar stays the main artifact and the Boot fat jar is the `-exec` jar (classes in a fat jar sit under `BOOT-INF` and would not be imported). A non-vacuity guard in `ArchitectureTest` fails the build if the three runtime application classes are not among the imported classes, because the runtime rules would otherwise pass on nothing.
