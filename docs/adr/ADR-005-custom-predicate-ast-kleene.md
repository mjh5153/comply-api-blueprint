# ADR-005: Custom predicate AST with Kleene three-valued logic

- Status: Accepted (Phase 1 record, implemented in Phase 4, 2026-11-07)
- Requirements: DEC-AST

## Context
Rule applicability must evaluate to true, false or unknown when context facts are missing. The results must be explainable and deterministic.

## Options
1. CEL. Two-valued, and adds a dependency to the core.
2. Drools. Heavy, and its rule state is opaque.
3. A typed JSON predicate AST evaluated in pure Java with Kleene logic.

## Decision
Option 3, in `comply-core` (`rules` context). Unknown propagates by the Kleene tables. Every evaluation records which facts were missing.

## Consequences
The grammar is owned and versioned by this project (ruleset_version). Its tests arrive in Phase 4.
