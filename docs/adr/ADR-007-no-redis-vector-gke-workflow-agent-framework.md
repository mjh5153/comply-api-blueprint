# ADR-007: No Redis, vector database, GKE, workflow engine or agent framework in the MVP

- Status: Accepted (Phase 1, 2026-11-07)
- Requirements: NG-07, NG-08, NG-09, ARCH-09, DATA-33, DATA-35, ING-23

## Context
Each extra platform adds operations, cost and another place where tenant data can leak.

## Decision
- NG-07: no GKE or Kubernetes. Cloud Run services and jobs only.
- NG-08: no multi-region active-active. A single region, with regional Cloud SQL HA in prod.
- NG-09 and DATA-33: no dedicated vector database, managed RAG product, embeddings or vector indexes until a measured retrieval requirement exists.
- DATA-35: no analytics or warehouse copies until a named metric cannot be served safely from the system of record.
- ING-23: no Redis. Idempotency and leases live in PostgreSQL.
- ARCH-09: none of the above, and no workflow engine or agent framework, without a new ADR that names the measured need.

## Revisit trigger
A load test (Phase 5) or a retrieval-quality evaluation shows that a named requirement cannot be met with PostgreSQL and Cloud Run. The new ADR must cite that measurement (PROC-05).
