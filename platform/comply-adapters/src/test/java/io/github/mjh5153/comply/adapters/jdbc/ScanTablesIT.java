package io.github.mjh5153.comply.adapters.jdbc;

import static io.github.mjh5153.comply.adapters.jdbc.SchemaIT.inTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The scan path tables of V9: immutable inputs, the database state machine, the admission counter and isolation. */
@Implements({"DATA-13", "SCAN-15", "REL-11", "INV-02", "AC-15", "SEC-08", "NFR-07", "ARCH-20"})
class ScanTablesIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final List<String> IMMUTABLE_TABLES = List.of("operating_context_version", "fact_assertion",
            "assessment_scope_version", "scope_regulation", "scope_item");

    final TenantId a = tenant();
    final TenantId b = tenant();
    final Login api = DB.loginAs("api_rw");
    final Login worker = DB.loginAs("worker_rw");
    final Login owner = DB.migrator();

    static TenantId tenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static JdbcClient admin() {
        return DB.admin();
    }

    static Published ruleset() {
        return ScanSeeds.publishedRuleset(DB, List.of("{\"always\":true}"), List.of("nist:ac-1"));
    }

    static void assertRefused(Runnable action, String sqlState, String message) {
        assertThatThrownBy(action::run).rootCause().isInstanceOf(SQLException.class)
                .hasMessageContaining(message)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo(sqlState));
    }

    /** Inputs for tenant A that every scan test needs: a context, a scope and one fact, regulation and item. */
    record Inputs(UUID context, UUID scope) {
    }

    Inputs inputs(TenantId tenant) {
        UUID context = ScanSeeds.context(admin(), tenant);
        UUID scope = ScanSeeds.scope(admin(), tenant, context);
        admin().sql("""
                insert into comply.fact_assertion (tenant_id, context_version_id, ordinal, fact_id, fact_version,
                    subject, value_state, value, source, method, observed_at, received_at, verification, late)
                values (:t, :c, 0, 'nist.system_in_scope', 1, 'system:one', 'KNOWN', 'true'::jsonb, 'ORGANIZATION',
                    'DECLARED', now(), now(), 'UNVERIFIED', false)""")
                .param("t", tenant.value()).param("c", context).update();
        admin().sql("insert into comply.scope_regulation (tenant_id, scope_version_id, prefix, included) "
                + "values (:t, :s, 'nist', true)").param("t", tenant.value()).param("s", scope).update();
        admin().sql("""
                insert into comply.scope_item (tenant_id, scope_version_id, ordinal, kind, ref, included, reason)
                values (:t, :s, 0, 'SYSTEM', 'system-one', true, 'seed')""")
                .param("t", tenant.value()).param("s", scope).update();
        return new Inputs(context, scope);
    }

    // The scan moves: a step is the next status and, for FAILED_RETRYABLE only, the status to resume at.
    record Step(String status, String resume) {
    }

    static Step to(String status) {
        return new Step(status, null);
    }

    static Step retryAt(String resume) {
        return new Step("FAILED_RETRYABLE", resume);
    }

    static int move(Login login, TenantId tenant, UUID scan, long version, Step step) {
        return inTenant(login, tenant, jdbc -> jdbc.sql("""
                update comply.scan set status = :s, version = :v + 1, resume_status = :r, status_changed_at = now(),
                    completed_at = case when :s = 'COMPLETED' then now() end
                where scan_id = :id and version = :v""")
                .param("s", step.status()).param("r", step.resume()).param("v", version).param("id", scan)
                .update());
    }

    /** Walks a fresh scan through the steps as the worker; every step must succeed. Returns the scan and its version. */
    record Walked(UUID scan, long version) {
    }

    Walked walk(TenantId tenant, Inputs in, Published published, Step... steps) {
        UUID scan = ScanSeeds.scan(admin(), tenant, in.context(), in.scope(), published);
        long version = 0;
        for (Step step : steps) {
            assertThat(move(worker, tenant, scan, version, step)).as("%s at version %d", step, version).isEqualTo(1);
            version++;
        }
        return new Walked(scan, version);
    }

    static long activeCount() {
        return admin().sql("select active_count from comply.scan_admission").query(Long.class).single();
    }

    @Test
    @Tag("DATA-13")
    void DATA13_contextAndScopeRowsCannotBeUpdatedOrDeleted() {
        inputs(a);
        for (String table : IMMUTABLE_TABLES) {
            String update = "update comply.%s set tenant_id = tenant_id".formatted(table);
            String delete = "delete from comply.%s".formatted(table);
            assertRefused(() -> inTenant(api, a, jdbc -> jdbc.sql(update).update()), "42501", "permission denied");
            assertRefused(() -> inTenant(api, a, jdbc -> jdbc.sql(delete).update()), "42501", "permission denied");
            assertRefused(() -> inTenant(owner, a, jdbc -> jdbc.sql(update).update()), "42501",
                    "the record is immutable");
            assertRefused(() -> inTenant(owner, a, jdbc -> jdbc.sql(delete).update()), "42501",
                    "the record is immutable");
        }
    }

    @Test
    @Tag("SCAN-15")
    void SCAN15_theDatabaseRefusesIllegalMovesAndStaleVersions() {
        Inputs in = inputs(a);
        Published published = ruleset();
        Step q = to("QUEUED");
        Step e = to("EVALUATING");
        Step r = to("RETRIEVING_EVIDENCE");
        Step x = to("EXPLAINING");
        Step p = to("PERSISTING");
        Step cr = to("CANCEL_REQUESTED");
        Step fp = to("FAILED_PERMANENT");
        Step expired = to("EXPIRED");
        // Every pair of check_scan_update's allowed set: the explicit moves, any non-CANCEL_REQUESTED status to
        // FAILED_RETRYABLE, FAILED_PERMANENT or CANCEL_REQUESTED, FAILED_RETRYABLE back to its resume status, and
        // the same-status bump in each working state.
        List<Step[]> legalChains = List.of(
                new Step[] {q, e, r, x, p, to("COMPLETED")},
                new Step[] {q, e, r, p},
                new Step[] {cr, to("CANCELLED")},
                new Step[] {expired},
                new Step[] {q, expired},
                new Step[] {q, e, retryAt("EVALUATING"), expired},
                new Step[] {retryAt("ACCEPTED"), fp},
                new Step[] {q, retryAt("QUEUED")},
                new Step[] {q, retryAt("QUEUED"), q},
                new Step[] {q, fp},
                new Step[] {q, cr},
                new Step[] {q, e, retryAt("EVALUATING"), e},
                new Step[] {q, e, retryAt("EVALUATING"), cr},
                new Step[] {q, e, fp},
                new Step[] {q, e, cr},
                new Step[] {q, e, e, e},
                new Step[] {q, e, r, r},
                new Step[] {q, e, r, retryAt("RETRIEVING_EVIDENCE"), r},
                new Step[] {q, e, r, fp},
                new Step[] {q, e, r, cr},
                new Step[] {q, e, r, x, x},
                new Step[] {q, e, r, x, retryAt("EXPLAINING"), x},
                new Step[] {q, e, r, x, fp},
                new Step[] {q, e, r, x, cr},
                new Step[] {q, e, r, p, p},
                new Step[] {q, e, r, p, retryAt("PERSISTING"), p},
                new Step[] {q, e, r, p, fp},
                new Step[] {q, e, r, p, cr});
        for (Step[] chain : legalChains) {
            Walked walked = walk(a, in, published, chain);
            assertThat(walked.version()).isEqualTo(chain.length);
            assertThat(admin().sql("select version from comply.scan where scan_id = :id").param("id", walked.scan())
                    .query(Long.class).single()).isEqualTo(chain.length);
        }

        Walked queued = walk(a, in, published, q);
        assertIllegal(queued, to("COMPLETED"), "scan transition not allowed");
        assertIllegal(walk(a, in, published, q, e, r, p, to("COMPLETED")), q, "scan is terminal");
        assertIllegal(walk(a, in, published, to("CANCEL_REQUESTED")), retryAt("ACCEPTED"),
                "scan transition not allowed");
        assertIllegal(walk(a, in, published, q, e, r, p, retryAt("PERSISTING")), e, "scan transition not allowed");
        assertIllegal(queued, q, "scan transition not allowed");

        assertRefused(() -> inTenant(worker, a, jdbc -> jdbc.sql("""
                update comply.scan set status = 'EVALUATING', version = :v + 2, status_changed_at = now()
                where scan_id = :id and version = :v""").param("v", queued.version()).param("id", queued.scan())
                .update()), "40001", "version must increase by one");
        assertIllegal(walk(a, in, published, cr), fp, "scan transition not allowed");
        assertIllegal(walk(a, in, published, q, e), expired, "scan transition not allowed");

        // Each of the 13 pinned columns is refused on update, by the trigger for the owner and by the column grant
        // for the worker.
        Map<String, Object> changed = new LinkedHashMap<>();
        for (String column : List.of("tenant_id", "scan_id", "context_version_id", "scope_version_id")) {
            changed.put(column, UUID.randomUUID());
        }
        Published other = ruleset();
        changed.put("catalog_version_id", other.catalogVersionId());
        changed.put("ruleset_version_id", other.rulesetVersionId());
        changed.put("engine_version", "engine/9");
        for (String column : List.of("classifier_version", "prompt_version", "model_version")) {
            changed.put(column, "changed");
        }
        changed.put("fingerprint", ScanSeeds.randomHash());
        changed.put("options_hash", ScanSeeds.randomHash());
        changed.put("accepted_at", OffsetDateTime.now().plusDays(1));
        assertThat(changed).hasSize(13);
        for (Map.Entry<String, Object> column : changed.entrySet()) {
            String update = "update comply.scan set %s = :v, version = version + 1 where scan_id = :id"
                    .formatted(column.getKey());
            assertRefused(() -> inTenant(owner, a, jdbc -> jdbc.sql(update).param("v", column.getValue())
                    .param("id", queued.scan()).update()), "42501", "pinned columns are immutable");
            assertRefused(() -> inTenant(worker, a, jdbc -> jdbc.sql(update).param("v", column.getValue())
                    .param("id", queued.scan()).update()), "42501", "permission denied");
        }
    }

    private void assertIllegal(Walked from, Step step, String message) {
        assertRefused(() -> move(worker, a, from.scan(), from.version(), step), "42501", message);
    }

    @Test
    @Tag("REL-11")
    void REL11_theAdmissionCounterFollowsScanStatusAndApiCannotWriteIt() {
        Inputs in = inputs(a);
        Published published = ruleset();
        long before = activeCount();
        UUID s1 = ScanSeeds.scan(admin(), a, in.context(), in.scope(), published);
        UUID s2 = ScanSeeds.scan(admin(), a, in.context(), in.scope(), published);
        ScanSeeds.scan(admin(), a, in.context(), in.scope(), published);
        assertThat(activeCount()).isEqualTo(before + 3);

        long version = 0;
        for (String status : List.of("QUEUED", "EVALUATING", "RETRIEVING_EVIDENCE", "PERSISTING", "COMPLETED")) {
            assertThat(move(worker, a, s1, version++, to(status))).isEqualTo(1);
        }
        assertThat(activeCount()).isEqualTo(before + 2);

        assertThat(move(worker, a, s2, 0, retryAt("ACCEPTED"))).isEqualTo(1);
        assertThat(activeCount()).isEqualTo(before + 2);

        assertRefused(() -> JdbcClient.create(api.dataSource())
                .sql("update comply.scan_admission set active_count = 0").update(), "42501", "permission denied");
    }

    @Test
    @Tag("INV-02")
    void INV02_aScanCannotReferenceAnUnpublishedRuleset() {
        Inputs in = inputs(a);
        Published published = ruleset();
        Published other = ruleset();
        // ScanSeeds advances the pointer, so the second seeded ruleset is the current one.
        assertThat(admin().sql("select catalog_version_id || ' ' || ruleset_version_id from comply.current_published")
                .query(String.class).single())
                .isEqualTo(other.catalogVersionId() + " " + other.rulesetVersionId());
        assertRefused(() -> ScanSeeds.scan(admin(), a, in.context(), in.scope(), "catalog_2099_01_01_1",
                "ruleset_2099_01_01_1"), "23503", "violates foreign key constraint");
        assertRefused(() -> ScanSeeds.scan(admin(), a, in.context(), in.scope(), published.catalogVersionId(),
                other.rulesetVersionId()), "23514", "scan_ruleset_bound");
        assertThat(ScanSeeds.scan(admin(), a, in.context(), in.scope(), published)).isNotNull();
    }

    /** One row of each tenant table for tenant :t, built on the ids in the named parameters. */
    static final Map<String, String> ROW_SQL = new LinkedHashMap<>();

    static {
        ROW_SQL.put("operating_context_version", "insert into comply.operating_context_version (tenant_id, "
                + "context_version_id, supersedes, content_hash, created_at) values (:t, :n, null, :h, now())");
        ROW_SQL.put("fact_assertion", """
                insert into comply.fact_assertion (tenant_id, context_version_id, ordinal, fact_id, fact_version,
                    subject, value_state, value, source, method, observed_at, received_at, verification, late)
                values (:t, :c, 0, 'nist.system_in_scope', 1, 'system:one', 'KNOWN', 'true'::jsonb, 'ORGANIZATION',
                    'DECLARED', now(), now(), 'UNVERIFIED', false)""");
        ROW_SQL.put("assessment_scope_version", "insert into comply.assessment_scope_version (tenant_id, "
                + "scope_version_id, context_version_id, supersedes, content_hash, created_at) "
                + "values (:t, :n, :c, null, :h, now())");
        ROW_SQL.put("scope_regulation", "insert into comply.scope_regulation (tenant_id, scope_version_id, prefix, "
                + "included) values (:t, :s, 'nist', true)");
        ROW_SQL.put("scope_item", """
                insert into comply.scope_item (tenant_id, scope_version_id, ordinal, kind, ref, included, reason)
                values (:t, :s, 0, 'SYSTEM', 'system-one', true, 'seed')""");
        ROW_SQL.put("scan", """
                insert into comply.scan (tenant_id, scan_id, status, version, resume_status, context_version_id,
                    scope_version_id, catalog_version_id, ruleset_version_id, engine_version, fingerprint,
                    options_hash, accepted_at, status_changed_at)
                values (:t, :n, 'ACCEPTED', 0, null, :c, :s, :cv, :rv, 'engine/1', :h, :h, now(), now())""");
        ROW_SQL.put("scan_idempotency_key", "insert into comply.scan_idempotency_key (tenant_id, idempotency_key, "
                + "request_hash, scan_id, created_at) values (:t, :k, :h, :sc, now())");
        ROW_SQL.put("scan_result", """
                insert into comply.scan_result (tenant_id, scan_id, rule_count, applicable_count,
                    not_applicable_count, exempt_count, out_of_scope_count, requires_more_information_count,
                    potentially_applicable_count, content_hash, evidence_bundle_hash, engine_version, evaluated_at)
                values (:t, :sc, 1, 1, 0, 0, 0, 0, 0, :h, :h, 'engine/1', now())""");
        ROW_SQL.put("applicability_result", """
                insert into comply.applicability_result (tenant_id, scan_id, rule_id, predicate_hash, result, value,
                    review_status, trace, matched, unmatched, facts_used, missing_facts, locators, engine_version,
                    evaluated_at)
                values (:t, :sc, :r, :h, 'APPLICABLE', 'TRUE', 'NOT_REQUIRED', '{}'::jsonb, array[]::text[],
                    array[]::text[], array[]::text[], array[]::text[], array['nist:ac-1'], 'engine/1', now())""");
    }

    static void insertRow(JdbcClient jdbc, String table, TenantId tenant, Inputs in, UUID scan, Published published) {
        jdbc.sql(ROW_SQL.get(table)).param("t", tenant.value()).param("n", UUID.randomUUID()).param("c", in.context())
                .param("s", in.scope()).param("sc", scan).param("r", published.ruleIds().get(0))
                .param("cv", published.catalogVersionId()).param("rv", published.rulesetVersionId())
                .param("h", ScanSeeds.randomHash()).param("k", "key-" + UUID.randomUUID()).update();
    }

    @Test
    @Tag("AC-15")
    @Tag("SEC-08")
    void AC15_SEC08_otherTenantsRowsAreInvisibleInEveryNewTable() {
        Inputs in = inputs(a);
        // inputs() already wrote A's fact, regulation and item; the other six tables get a row now.
        Published published = ruleset();
        UUID scan = ScanSeeds.scan(admin(), a, in.context(), in.scope(), published);
        for (String table : List.of("operating_context_version", "assessment_scope_version", "scan_idempotency_key",
                "scan_result", "applicability_result")) {
            insertRow(admin(), table, a, in, scan, published);
        }
        assertThat(ROW_SQL.keySet()).hasSize(9);
        Map<String, Login> writers = new LinkedHashMap<>();
        for (String table : ROW_SQL.keySet()) {
            writers.put(table, table.equals("scan_result") || table.equals("applicability_result") ? worker : api);
        }
        for (Map.Entry<String, Login> writer : writers.entrySet()) {
            String table = writer.getKey();
            String count = "select count(*) from comply.%s where tenant_id = :a".formatted(table);
            long own = inTenant(api, a, jdbc -> jdbc.sql(count).param("a", a.value()).query(Long.class).single());
            long foreign = inTenant(api, b, jdbc -> jdbc.sql(count).param("a", a.value()).query(Long.class).single());
            assertThat(own).as("%s visible to its tenant", table).isGreaterThanOrEqualTo(1);
            assertThat(foreign).as("%s invisible to another tenant", table).isZero();
            assertRefused(() -> inTenant(writer.getValue(), b, jdbc -> {
                insertRow(jdbc, table, a, in, scan, published);
                return null;
            }), "42501", "row-level security");
        }
    }

    @Test
    @Tag("NFR-07")
    @Tag("ARCH-20")
    void NFR07_ARCH20_theEvidenceBundleTableHasNoTenantColumn() {
        List<String> columns = admin().sql("select column_name from information_schema.columns "
                + "where table_schema = 'comply' and table_name = 'evidence_bundle'").query(String.class).list();
        assertThat(Set.copyOf(columns)).containsExactlyInAnyOrder("catalog_version_id", "rule_set_hash",
                "bundle_hash", "body", "created_at");
        assertThat(columns).hasSize(5);
        for (String table : List.of("evidence_bundle", "scan_admission")) {
            assertThat(admin().sql("select relrowsecurity or relforcerowsecurity from pg_class "
                    + "where oid = ('comply.' || :t)::regclass").param("t", table).query(Boolean.class).single())
                    .as("%s has no RLS", table).isFalse();
            assertThat(admin().sql("select count(*) from pg_policies where schemaname = 'comply' and tablename = :t")
                    .param("t", table).query(Long.class).single()).as("%s has no policy", table).isZero();
        }
    }
}
