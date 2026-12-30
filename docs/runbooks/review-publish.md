<!-- implements: TF-12, FR-13, AGT-29 -->
# Review and publish runbook

A normalization run writes a draft catalog (`comply.catalog_draft`, state `DRAFT_PARSED`). A human
reviewer validates and approves it; a different human publisher publishes it. Publication creates
an immutable catalog version and an empty ruleset version and advances the current-version
pointer, all in one transaction. The four admin endpoints live in `comply-api`:
`POST /v1/admin/catalog-drafts/{draftId}/validate`, `/approve`, `/reject` and `/publish`.

## Prerequisites

Two deployment secrets must be set on `comply-api`. Both are set on dev from the P5b deployment: Terraform sets `COMPLY_OPERATOR_TENANT_ID` from `operator_tenant_id`, and the publisher login from the `comply-db-publisher-credential` secret.

| Secret | Holds | Without it |
|---|---|---|
| `COMPLY_OPERATOR_TENANT_ID` | The operator tenant UUID. Only principals of this tenant may use the admin endpoints. | Every call is denied: 403 `NOT_OPERATOR`. |
| `COMPLY_PUBLISHER_DB_URL`, `COMPLY_PUBLISHER_DB_USER`, `COMPLY_PUBLISHER_DB_PASSWORD` | A LOGIN member of the `publisher` database role. It is the only role that can write the published tables or move the pointer (AGT-29). | `publish` returns 503 `UNAVAILABLE`; the service fails closed. |

Roles come from the token: `CATALOG_REVIEWER` (validate, approve, reject) and `CATALOG_PUBLISHER`
(publish). The platform administrator who runs the identity provider for the operator tenant issues
them, and only to named people. One person must not approve and publish the same draft: the
service refuses it with 403 `SEPARATION_OF_DUTIES`, even for a principal holding both roles. Give
the two roles to different people.

Use a token as `<token>` below. Never paste a real token into a ticket, chat or shell history.

## Workflow

Find the draft id with a read-only query as a member of `api_rw`:

```sql
select draft_id, state, created_at from comply.catalog_draft
where state in ('DRAFT_PARSED', 'VALIDATED', 'HUMAN_APPROVED') order by created_at;
```

On GCP, where the database has only a private address, the bootstrap job runs the same read-only query and
adds each draft's source:
`gcloud run jobs execute comply-db-bootstrap --region=<region> --project=<project> --args=drafts --wait`.
Its log lines read `draft|<draftId>|<state>|<sourceId>|<requestKey>|<createdAt>`.

1. Reviewer validates. The checks are: the run succeeded, every unit matches its canonical schema,
   every unit has a locator, no two units share a citation, and the draft does not repeat content the
   current catalog already holds.

```
curl -sS -X POST https://<api-host>/v1/admin/catalog-drafts/<draftId>/validate \
  -H "Authorization: Bearer <token>"
```

   Success: `{"draftId":"<draftId>","state":"VALIDATED","version":1,"outcome":"SUCCEEDED","findings":[]}`.
   A failed validation still returns 200, with `"outcome":"FAILED"`, the state unchanged and the
   findings listed (`RUN_NOT_SUCCEEDED`, `UNIT_SCHEMA_INVALID`, `LOCATOR_MISSING`,
   `DUPLICATE_CITATION`, `CURRENT_CONFLICT`, `CARRY_DECISION_MISSING`, `RULE_UNIT_AMBIGUOUS`, `STALE_COPY`, `RETIRED_RULE_RESURRECTION`).
   The last four are explained in `docs/runbooks/carry-forward.md`. The failed check is recorded as a review decision.
   Fix the cause (a new normalization run makes a new draft) or reject the draft.

2. Reviewer approves (state `HUMAN_APPROVED`).

```
curl -sS -X POST https://<api-host>/v1/admin/catalog-drafts/<draftId>/approve \
  -H "Authorization: Bearer <token>"
```

3. A different person, the publisher, publishes.

```
curl -sS -X POST https://<api-host>/v1/admin/catalog-drafts/<draftId>/publish \
  -H "Authorization: Bearer <token>"
```

   Success: state `PUBLISHED`, `catalogVersionId` (`catalog_<yyyy>_<mm>_<dd>_<n>`),
   `rulesetVersionId` (`ruleset_<yyyy>_<mm>_<dd>_<n>`, same date and `n`) and
   `"acknowledgment":"PUBLISHED_COMMITTED"`. That acknowledgment is sent only after the transaction
   commits. Without it, assume nothing was published and read the draft's state before retrying.

4. Reject. The reason is one of a fixed list (`SOURCE_DEFECT`, `PARSER_DEFECT`,
   `SUPERSEDED_BY_NEWER_DRAFT`, `OUT_OF_SCOPE`, `OTHER`); free text is not accepted.

```
curl -sS -X POST https://<api-host>/v1/admin/catalog-drafts/<draftId>/reject \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -d '{"reason":"SOURCE_DEFECT"}'
```

   Result: state `REJECTED`.

## Errors

Errors are `application/problem+json`; the body carries `code`, and `type` is
`urn:comply:problem:` plus the lower-case code with `-`.

| Status | Code | Meaning | Operator action |
|---|---|---|---|
| 400 | `INVALID_REQUEST` | The draft id is not a UUID, or the body is not the exact reject body. | Fix the request. |
| 401 | `unauthenticated` | Missing or invalid token. | Get a new token. |
| 403 | `NOT_OPERATOR` | The caller is not in the operator tenant, or `COMPLY_OPERATOR_TENANT_ID` is unset. | Check the token's tenant and the secret. |
| 403 | `MISSING_ROLE` | The token lacks the role for this action. | Ask the identity administrator for the role; do not share tokens. |
| 403 | `SEPARATION_OF_DUTIES` | The caller approved this draft and is now publishing it. | Have the other person publish. |
| 404 | `DRAFT_NOT_FOUND` | No such draft. | Re-read the id from the query above. |
| 409 | `CARRY_BASE_CHANGED` | A carry decision's `baseHash` no longer matches the unit and its supporting units. | Re-read `GET …/carry-forward` and decide again on the new hash. See `carry-forward.md`. |
| 422 | `CARRY_NOT_PENDING` | The locator in a carry decision is not pending for this draft. | Re-read `GET …/carry-forward`; only the `pending[]` locators take a decision. |
| 409 | `ILLEGAL_TRANSITION` | The draft's state does not allow this action (for example, publishing an unapproved draft). | Read the draft's state and follow the workflow in order. |
| 409 | `CONCURRENT_UPDATE` | Someone else changed the draft at the same time. | Re-read the state and retry. |
| 409 | `PUBLICATION_CONFLICT` | The publication transaction lost a race or hit a conflict; nothing was published. | Re-read the draft and the current catalog, then retry once. If it repeats, stop and escalate. |
| 503 | `UNAVAILABLE` | The publisher database pool is unconfigured or the database is unreachable. | Check the `COMPLY_PUBLISHER_DB_*` secrets and Cloud SQL health. |

## Audit and evidence (TF-12)

Publication is the audited one-off command. Every publish writes one row to
`comply.catalog_audit_event` with `action = 'catalog.publish'`, `target_type = 'catalog_version'`,
`target_ref` the catalog id and `target_version` the ruleset id, in the same transaction as the
versions. Publish history, read-only:

```sql
select occurred_at, actor_ref, target_ref as catalog_version_id, target_version as ruleset_version_id, outcome
from comply.catalog_audit_event
where action = 'catalog.publish'
order by occurred_at desc;
```

Each validate, approve and reject also writes a review decision (`comply.review_decision`,
insert-only). On published rows (catalog and ruleset versions, members, status history), triggers
reject plain DML (UPDATE, DELETE and TRUNCATE) for every role, the database superuser included. A
table owner or superuser could still disable the triggers; that is outside normal operation.

## Observability

- Log event `review_action`, one per action, with `review_action`, `draft_id`, `subject_ref`,
  `outcome`, `reason` and `duration_ms`. `subject_ref` is `sr_` plus 32 hex characters, never the
  person's identity. No unit text or exception message is logged.
- Span `comply.review` (one per action; low-cardinality key `outcome`).
- Gauges, in seconds: `comply.review.draft.age{status}` for `draft_parsed`, `validated` and
  `human_approved`, and `comply.review.publication.lag` (draft creation to publication for the
  current catalog).
- Suggested alerts: `comply.review.draft.age{status="human_approved"}` above 7 days (an approved
  draft nobody published); `comply.review.publication.lag` above 14 days. Neither alert exists in
  Terraform yet.

## Rollback

No version is ever edited. To withdraw a bad catalog, publish a corrected draft: the new version
supersedes the old one, which stays in history. Restoring an earlier version as current is P4 and
is not available in P3a.
