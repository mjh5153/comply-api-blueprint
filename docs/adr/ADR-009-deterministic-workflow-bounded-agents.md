# ADR-009: Deterministic workflow with bounded agent stages (no ADK in the MVP)

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: NG-06, ARCH-14, AGT-01, AGT-09, AGT-10, AGT-30

## Context
NG-06 excludes a generic agent swarm. Model output must never become a published rule without validation and human approval.

## Options
1. An agent framework (ADK or similar) orchestrating open-ended tool use.
2. A deterministic pipeline in which model calls are bounded stages behind the `ModelGateway` port: fixed prompt version, maximum output tokens, schema-validated output and a feature flag.

## Decision
Option 2. There is no agent framework dependency, and the workflow stays in the Java services and state machine (AGT-30). Each stage records `prompt_version` and `model_id`. The `ModelGateway` port (`invoke(ModelRequest)`) exists from Phase 1; `ModelRequest` carries `promptVersion`, `modelId` and `maxOutputTokens`, and rejects a token bound outside 1..8192. The Vertex adapter, schema validation, the feature flag and the extraction-proposal stage arrive in Phase 3.
