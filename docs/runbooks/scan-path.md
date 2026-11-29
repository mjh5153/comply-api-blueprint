<!-- implements: FR-09, REL-06, DEC-RELAY, DEC-RELAY-ROLE, OBS-12, OBS-19, SCAN-23 -->
# Scan path runbook

## What it does

A tenant creates an operating context and an assessment scope, then asks for a scan. The API accepts the scan
durably, a worker evaluates every rule of the pinned published ruleset against the context and scope, and the
tenant reads the stored result. The result is a pure function of the pinned versions, so a scan can be repeated
and a stored result can be reproduced from the versions it names.

## Message flow

1. **API accept.** `POST /v1/scans` (header `Idempotency-Key`) pins the context, scope, catalog and ruleset
   versions, inserts the `scan` row in state `ACCEPTED` and an `outbox_event` row (`scan.requested`, schema
   version 1) in one transaction, and answers `202` with the scan id. A matching request under a new key answers
   `200` with `deduplicated: true` and the same scan id, and publishes nothing.
2. **Fast path.** After the commit, the API publishes the message to the Pub/Sub topic `comply-scan-commands`
   and marks the outbox row published. If the publish fails, the scan and its outbox row stay committed; the
   drain delivers them.
3. **Drain.** The Cloud Scheduler job `comply-outbox-drain` (`* * * * *`, OIDC) calls
   `POST /internal/outbox/drain` every minute. The drain publishes unpublished rows older than
   `comply.relay.drain-age` (`PT30S`) on the relay pool, in batches of `comply.relay.batch` (100). A row
   published twice is harmless: the worker treats a repeated delivery as a duplicate. When a state write loses
   to another writer (for example the relay moving the scan `ACCEPTED` to `QUEUED`), the worker re-reads the
   scan and runs it again, up to three passes. A scan that is finished, or whose stage lease another delivery
   holds, is a duplicate and is acknowledged. A scan that can still run after the third pass is answered
   `503` (counted as `transient`) so Pub/Sub redelivers it.
4. **Push.** The push subscription `comply-scan-commands-worker` (ack deadline 60 s, retry backoff 10 s to
   600 s, `max_delivery_attempts = 5`) posts each message to the worker at `POST /internal/pubsub/scan-commands`.
   The worker authenticates the push, decodes the message, and only then binds the tenant the message names.
5. **Execute.** The worker moves the scan `QUEUED`, `EVALUATING`, `RETRIEVING_EVIDENCE`, `PERSISTING`,
   `COMPLETED`, stores one `scan_result` row and one `applicability_result` row per rule, and answers `204`.
   Transient failures (database interruption, timeouts) answer a retryable status and Pub/Sub redelivers.
   Permanent failures record `failure_code` on the scan (`SCAN_RULE_INVALID`, `PINNED_VERSION_MISSING`) and
   acknowledge the message.
6. **Read.** `GET /v1/scans/{scanId}` shows `COMPLETED` with `acknowledgment: RESULT_PERSISTED`;
   `GET /v1/scans/{scanId}/result` returns the counts, the per-rule results with traces and locators, the content
   hash and the evidence bundle hash.

Scan states: `ACCEPTED`, `QUEUED`, `EVALUATING`, `RETRIEVING_EVIDENCE`, `PERSISTING`, `COMPLETED`,
`FAILED_RETRYABLE`, `FAILED_PERMANENT`, `CANCEL_REQUESTED`, `CANCELLED`, `EXPIRED`.

## Reading the meters

All meters carry only the tags below, never a tenant, scan or rule id.

| Meter | Type | Tags | Read it as |
|---|---|---|---|
| `comply.scan.requests` | counter | `outcome` = `accepted`, `deduplicated`, `rejected`; `reason` = an error code in lower case, or `none` | Intake. A rise in `rejected` with `admission_limit` means tenants hit the admission cap (2 active per tenant, 25 globally). |
| `comply.scan.active` | gauge | none | Scans in a non-terminal state, globally. |
| `comply.scan.tenant_active` | distribution summary | none | The tenant's active count, recorded at each admission. |
| `comply.scan.duration` | timer, percentiles 0.5, 0.95, 0.99 | `stage` = `end_to_end`, `evaluating`, `retrieving_evidence`, `persisting` | Stage latency. `end_to_end` is the worker's handling time for the delivery that completes the scan, not the time from accept to complete. |
| `comply.outbox.oldest_unpublished_age` | gauge, seconds | none | Age of the oldest outbox row not yet published. Healthy is near zero; it grows when both the fast path and the drain fail. |
| `comply.outbox.publish` | counter | `outcome` = `published`, `failed`; `kind` = `fast_path`, `drain` | Publish attempts. Many `failed` fast-path attempts with healthy `drain` publishes means Pub/Sub is slow or refusing and the drain is carrying the load. |
| `comply.scan.deliveries` | counter | `outcome` = `processed`, `duplicate`, `stale`, `poison`, `transient`, `permanent`, `cancelled`, `expired` | Worker deliveries. `poison` is a message that does not decode and is refused with 400. `transient` redeliveries that persist point at the database. |
| `comply.scan.results` | counter | `status` = the result enum in lower case | Counts of each applicability status stored. |
| `comply.scan.rule_count` | distribution summary | none | Rules per scan. |
| `comply.scan.missing_fact_rate` | distribution summary | none | The share of results that lack a fact. A rise means tenants supply fewer of the facts the rules need. |

Percentile series are not exported as separate series today; read the timer's snapshot or add histogram buckets
(a human decision, see the gate evidence).

## Alerts

| Alert | Fires when | Meaning and first step |
|---|---|---|
| `comply: scan command dead letters` | Any dead-lettered message (`dead_letter_message_count` above `dlq_alert_threshold`, default 0) is held for five minutes. | A message failed five deliveries. Follow "Dead letters" below. |
| `comply: scan command oldest unacked age` | The oldest unacknowledged scan command is older than `unacked_age_alert_seconds` (default 600 s). | The worker is down, refusing pushes (check the push authenticator and the OIDC identity), or a scan is repeatedly failing. Check worker logs for `transient` or `poison` deliveries. |
| `comply: outbox oldest unpublished age` | The oldest unpublished outbox row is older than `outbox_age_alert_seconds` (default 120 s) for two minutes. | Neither the fast path nor the drain is publishing. Check that the `comply-outbox-drain` Scheduler job runs, that `POST /internal/outbox/drain` does not answer `503 RELAY_NOT_CONFIGURED` or `401`, and that the relay login can connect. This alert has no data until a metrics export pipeline exists (see the gate evidence). |

## Dead letters

A message lands in the dead-letter topic `comply-scan-commands-dlq` after five failed deliveries. Pull it from the
subscription `comply-scan-commands-dlq-ops`. Pulling does not acknowledge it.

1. Pull the message from `comply-scan-commands-dlq-ops` without acknowledging it. The payload is
   `{"schemaVersion":1,"scanId":"<uuid>","tenantRef":"<tenant uuid>","fingerprint":"sha256:..."}`.
2. Note the `scanId` and the tenant. Do not paste the payload into tickets or chat beyond the scan id.
3. Check the scan's status with the tenant's read (`GET /v1/scans/{scanId}`) or through the operator's database
   access. The cases:
   - `COMPLETED`, `FAILED_PERMANENT`, `CANCELLED`, `EXPIRED`: the scan is terminal and needs no replay. Replay of a
     terminal scan answers `409 SCAN_TERMINAL`. Acknowledge the DLQ message.
   - `ACCEPTED`, `QUEUED`, `EVALUATING`, `RETRIEVING_EVIDENCE`, `PERSISTING`, `FAILED_RETRYABLE`,
     `CANCEL_REQUESTED`: replay it.
4. Replay with `POST /v1/admin/scans/{scanId}/replay?tenant=<tenant uuid>`. The caller must be a principal of the
   operator tenant (`comply.operator-tenant-id`) with the role `SCAN_OPERATOR`; anything else answers
   `403 NOT_OPERATOR`. The replay writes a fresh outbox row with the same payload, publishes it, and writes a
   `scan.replay` audit event in the target tenant. It answers `202` with the new event id.
5. Wait for the scan to reach a terminal state, then acknowledge the DLQ message. Acknowledge only after the
   replay succeeded. If the replay failed, leave the message in the subscription and investigate.

If the same scan dead-letters again, read the scan's `failureCode`. A persistent `INTERNAL` failure means a bug
in the worker, not bad data; escalate instead of replaying repeatedly.

## A stuck CANCEL_REQUESTED scan

A tenant's cancel moves the scan to `CANCEL_REQUESTED`; the worker moves it to `CANCELLED` when it next handles
the scan's message. If that message was dead-lettered, the scan stays in `CANCEL_REQUESTED` and holds an
admission slot. Replay it as above; the worker observes `CANCEL_REQUESTED` and cancels it.

A stale cancel also finishes itself. A scan that stays in `CANCEL_REQUESTED` for longer than
`comply.scan.stage-lease` (`PT5M`) becomes `CANCELLED` on the next status read (`GET /v1/scans/{scanId}`), the next
accept for that tenant, or the next delivery of its message. Replay is therefore only needed to free the slot sooner
for a tenant that makes no reads and no accepts.

## Expiry

Expiry is lazy. It applies in three places: the status read, the accept for that tenant, and the worker's
handling of a message.

- A scan that stays in `ACCEPTED`, `QUEUED` or `FAILED_RETRYABLE` past `comply.scan.expiry` (`PT1H`) becomes
  `EXPIRED`.
- A scan stuck in a working state (`EVALUATING`, `RETRIEVING_EVIDENCE`, `EXPLAINING` or `PERSISTING`) becomes
  `EXPIRED` only when it is past both `comply.scan.expiry` and `comply.scan.stage-lease` (`PT5M`) since its last
  status change; a live worker renews the lease, so a scan inside either bound is left to its worker. It passes
  through `FAILED_RETRYABLE` (remembering the stage it was in) on the way to `EXPIRED`. When the worker finds such a
  scan on delivery it records the delivery outcome `expired` and does not run it.
- A `CANCEL_REQUESTED` scan past the stage lease becomes `CANCELLED` (see above).

There is no global sweep and no stale-scan alert yet; both come in P5 (decision 19). Until then a tenant with no
new traffic can hold a stale scan, expired or not yet marked, against the admission cap, and that scan still counts
toward the global limit.

## Relay credential

The outbox drain publishes for every tenant, so it runs on its own small connection pool, logged in as
`comply_relay`, a member of the NOLOGIN group role `outbox_relay`. The role can read the outbox and set
`published_at` once, and nothing else.

- The secret is `comply-db-relay-credential` in Secret Manager. Terraform creates the secret container only.
- The operator creates the `comply_relay` login, adds it to `outbox_relay`, and stores its password as the
  secret's value before the first deployment. Never write the value in this runbook, a ticket or a log.
- The API reads it as `COMPLY_RELAY_DB_URL`, `COMPLY_RELAY_DB_USERNAME` and `COMPLY_RELAY_DB_PASSWORD`. When these
  are empty, `POST /internal/outbox/drain` answers `503 RELAY_NOT_CONFIGURED` and the fast path alone carries
  delivery.

## Credentials (DEC-CRED)

Two leaked DB passwords remain in git history and must be rotated before the first deployment. This runbook holds
no credential values and none is to be added to an allowlist or ignore file.
