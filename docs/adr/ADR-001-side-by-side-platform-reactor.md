# ADR-001: Side-by-side `platform/` reactor next to the untouched prototype

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: DEC-PROTO, DEC-SSRF-RISK, CUR-02, TF-01

## Context
The repository root is a Spring Boot prototype deployed to Render from `pom.xml`, `src/`, `Dockerfile` and `render.yaml`. The human decided that the prototype must not be affected (DEC-PROTO).

## Options
1. Convert the root into a multi-module reactor. This changes the Render build.
2. Create a new repository. This loses the shared history and CI, and contradicts TF-01 (one repository).
3. Add a separate `platform/` reactor with its own wrapper and leave the root untouched.

## Decision
Option 3. `PrototypeIsolationTest` fails the build if any prototype path differs from the branch base. CI keeps the prototype `build` job byte-identical (planned, Task 17).

## Consequences
Two Maven builds exist in one repository until the prototype is retired. The platform never reuses prototype code (DEC-SSRF-RISK, CUR-02).
