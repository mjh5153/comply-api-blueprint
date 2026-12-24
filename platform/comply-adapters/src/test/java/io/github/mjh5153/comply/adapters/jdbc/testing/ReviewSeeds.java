package io.github.mjh5153.comply.adapters.jdbc.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.PublisherPool;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

/** Seeds runs, units and drafts for the review and publication ITs (comply-adapters and comply-api). */
@Implements({"FR-07"})
public final class ReviewSeeds {
    public record Seeded(UUID draftId, UUID runId) {
    }

    /**
     * Every seeded NIST run shares one request key, so a newer published seed replaces the older one in the cumulative
     * catalog (decision 1) instead of adding a second {@code nist:ac-1}: carry-forward refuses a catalog whose member
     * runs share a locator (RKG-0, DUPLICATE_CITATION), and the test database is shared by every IT in the JVM.
     */
    public static final String REQUEST_KEY = "review-seeds";

    private static final String CATALOG_BODY = "{\"name\": \"catalog\", \"uuid\": \"u\"}";
    private static final String CONTROL_BODY = "{\"id\": \"ac-1\", \"title\": \"Policy and Procedures\", \"withdrawn\": false}";
    private static final String INVALID_CONTROL_BODY = "{\"unexpected\": true}";

    private final PostgresTestDatabase db;

    public ReviewSeeds(PostgresTestDatabase db) {
        this.db = db;
    }

    /** A two-connection publisher pool for a test login; main code only takes url, user and password. */
    public static PublisherPool publisherPool(PostgresTestDatabase.Login login) {
        return PublisherPool.configured(login.url(), login.username(), login.password(), 2);
    }

    public Seeded nistDraft() {
        return seed("SUCCEEDED", CONTROL_BODY, 0);
    }

    /** A draft whose created_at lies the given number of seconds in the past (created_at is immutable once inserted). */
    public Seeded nistDraftCreatedSecondsAgo(long seconds) {
        return seed("SUCCEEDED", CONTROL_BODY, seconds);
    }

    public Seeded nistDraftWithInvalidUnit() {
        return seed("SUCCEEDED", INVALID_CONTROL_BODY, 0);
    }

    /** A draft over a FAILED run: impossible through ingestion, so it exercises RUN_NOT_SUCCEEDED. */
    public Seeded failedRunDraft() {
        return seed("FAILED", null, 0);
    }

    /** Moves a draft to HUMAN_APPROVED through VALIDATED as if the reviewer had validated and approved it. */
    public void approve(UUID draftId, String subjectRef) {
        db.admin().sql("update comply.catalog_draft set state = 'VALIDATED', version = version + 1 "
                + "where draft_id = :d and state = 'DRAFT_PARSED'").param("d", draftId).update();
        db.admin().sql("update comply.catalog_draft set state = 'HUMAN_APPROVED', version = version + 1 "
                + "where draft_id = :d and state = 'VALIDATED'").param("d", draftId).update();
        db.admin().sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role, decided_at, findings)
                values (:id, :d, 'APPROVE', 'SUCCEEDED', :s, 'CATALOG_REVIEWER', now(), '{}')""")
                .param("id", UUID.randomUUID()).param("d", draftId).param("s", subjectRef).update();
    }

    public String state(UUID draftId) {
        return db.admin().sql("select state from comply.catalog_draft where draft_id = :d").param("d", draftId)
                .query(String.class).single();
    }

    public long count(String table) {
        return db.admin().sql("select count(*) from comply." + table).query(Long.class).single();
    }

    /** A draft created at the given instant; tests use far-future instants to own the first page of the list. */
    public Seeded nistDraftCreatedAt(Instant createdAt) {
        return seed("SUCCEEDED", CONTROL_BODY, 0, createdAt);
    }

    private Seeded seed(String status, String controlBody, long ageSeconds) {
        return seed(status, controlBody, ageSeconds, null);
    }

    private Seeded seed(String status, String controlBody, long ageSeconds, Instant createdAt) {
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        boolean succeeded = status.equals("SUCCEEDED");
        db.admin().sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, 'nist-sp-800-53-r5', :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    :status, :reason, :count, now())""")
                .param("run", run).param("request", REQUEST_KEY)
                .param("hash", randomHash()).param("registry", randomHash()).param("status", status)
                .param("reason", succeeded ? null : "PARSE_ERROR").param("count", succeeded ? 2 : 0).update();
        if (succeeded) {
            unit(run, "nist:catalog", null, "PART", CATALOG_BODY);
            unit(run, "nist:ac-1", "nist:catalog", "CONTROL", controlBody);
        }
        db.admin().sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) values (:d, :r, "
                        + "'DRAFT_PARSED', 0, coalesce(cast(:at as timestamptz), now() - make_interval(secs => :age)))")
                .param("d", draft).param("r", run).param("age", ageSeconds)
                .param("at", createdAt == null ? null : createdAt.atOffset(ZoneOffset.UTC)).update();
        return new Seeded(draft, run);
    }

    private void unit(UUID run, String locator, String parent, String kind, String body) {
        db.admin().sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (:run, :locator, :parent, 1, :kind, cast(:body as jsonb))""")
                .param("run", run).param("locator", locator).param("parent", parent).param("kind", kind)
                .param("body", body).update();
    }

    private static String randomHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
