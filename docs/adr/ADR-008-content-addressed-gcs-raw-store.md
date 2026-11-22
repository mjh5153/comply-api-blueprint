# ADR-008: Content-addressed, create-only GCS raw store

- Status: Accepted (Phase 1 record, implemented in Phase 2, 2026-11-07)
- Requirements: DATA-36, GCP-06

## Context
Raw retrievals from allow-listed authorities must be immutable and provably identical to what was fetched.

## Decision
Objects are named by `sha256:<hex>` (`ContentHash`: the literal prefix `sha256:` plus 64 lowercase hex digits, enforced by the core record and by the `comply.content_hash` database domain) and written with a create-only precondition. The bucket uses retention and lifecycle policies referenced by `DispositionPolicyId`, never by durations in code (DATA-27). The `RawArtifactStore` port (`putIfAbsent(content, mediaType)` returning the `ContentHash`, and `get(hash)`) exists from Phase 1; the GCS adapter and the bucket policies arrive in Phase 2.
