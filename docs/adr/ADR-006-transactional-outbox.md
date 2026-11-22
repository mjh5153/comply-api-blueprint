# ADR-006: Transactional outbox with fast path and scheduled drain

- Status: Accepted (Phase 1 table and writer, relay in Phase 4, 2026-11-07)
- Requirements: REL-02, DATA-19

## Context
A business change and its event must not diverge when Pub/Sub is unavailable.

## Options
1. Publish directly after commit. The event is lost if the process dies.
2. Change data capture. Another moving part.
3. An outbox row in the same transaction, a fast-path publish after commit, and a scheduled drain of unpublished rows.

## Decision
Option 3. `comply.outbox_event` is tenant-scoped under RLS, keyed by `(tenant_id, event_id)`, and inserts are idempotent (`INSERT ... ON CONFLICT (tenant_id, event_id) DO NOTHING` in `JdbcOutboxWriter`, behind the core `OutboxWriter` port). The payload is bounded to 2048 bytes by a table CHECK on `octet_length(payload::text)` and is meant to carry references only. Consumers must be idempotent because delivery is at least once.

## Consequences
Phase 1 delivers the table, the grants (`api_rw` and `worker_rw` insert and select; only `worker_rw` may update `published_at`) and the writer. The relay role and the cross-tenant drain design are open for Phase 4 (spec section 11.4).
