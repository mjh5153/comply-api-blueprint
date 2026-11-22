# ADR-009: Deterministic workflow with bounded agent stages (no ADK in the MVP)

- Status: Accepted (Phase 1 record, stages implemented in Phase 3, 2026-11-07)
- Requirements: NG-06, ARCH-14, AGT-01, AGT-09, AGT-10, AGT-11, AGT-30

## Context
NG-06 excludes a generic agent swarm. Model output must never become a published rule without validation and human approval.

## Options
1. An agent framework (ADK or similar) orchestrating open-ended tool use, such as a ReAct loop or a swarm of cooperating agents.
2. A deterministic pipeline in which model calls are bounded stages behind the `ModelGateway` port: fixed prompt version, maximum output tokens, schema-validated output and a feature flag.

## Decision
Option 2, a custom deterministic workflow (AGT-01) using the custom-logic, sequential, review/critique and human-in-the-loop pattern (ARCH-14). There is no agent framework dependency, and the workflow stays in the Java services and state machine (AGT-30).
- ReAct-style open-ended tool loops are rejected: fetch, normalize and evaluate paths must be reproducible and bounded (AGT-09).
- Agent swarms are rejected: their coordination, latency, cost and convergence risk add no MVP value (AGT-10).
- Long-term conversational memory is rejected: published evidence, versions and audit records are the only authoritative state (AGT-11).

The `ModelGateway` port (`invoke(ModelRequest)`) exists from Phase 1. `ModelRequest` carries `promptVersion`, `modelId` and `maxOutputTokens`, and rejects a token bound outside 1..8192. In Phase 3 each stage will record `prompt_version` and `model_id`; the Vertex adapter, schema validation, the feature flag and the extraction-proposal stage also arrive then.
