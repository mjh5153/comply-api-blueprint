package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * AC-17 rollback rehearsal (decision 12): from V16, each rollback script in turn must leave the schema identical to a
 * database migrated fresh to the previous version, down to V5; migrating forward again must equal a fresh V16.
 */
@Implements({"AC-17"})
class MigrationRollbackIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final int FIRST_ROLLED_BACK = 6;
    static final int LATEST = 16;
    /** The version the two R15 tests start from: they exercise R15 itself, not the latest rollback. */
    static final int V15 = 15;

    @Test
    @Tag("AC-17")
    void AC17_eachRollbackScriptRestoresThePreviousSchemaAndForwardMigrationRestoresTheLatest() throws Exception {
        Map<Integer, List<String>> reference = new TreeMap<>();
        Login ref = scratchDatabase("rb_reference");
        for (int v = FIRST_ROLLED_BACK - 1; v <= LATEST; v++) {
            migrate(ref, v);
            reference.put(v, snapshot(ref));
        }

        Login rehearsal = scratchDatabase("rb_rehearsal");
        migrate(rehearsal, LATEST);
        seed(rehearsal);
        for (int v = LATEST; v >= FIRST_ROLLED_BACK; v--) {
            rollBack(rehearsal, v);
            assertThat(snapshot(rehearsal)).as("after R%d the schema equals a fresh V%d", v, v - 1)
                    .containsExactlyElementsOf(reference.get(v - 1));
        }

        migrate(rehearsal, LATEST);
        assertThat(snapshot(rehearsal)).as("forward again equals a fresh V%d", LATEST)
                .containsExactlyElementsOf(reference.get(LATEST));
    }

    /**
     * R15 after a V15 validation recorded the two V15 finding codes (review_decision is append-only): the rollback
     * succeeds, keeps those rows, and leaves the V14 findings list NOT VALID, so new rows are checked and old ones are
     * not. It drops the carry decision table; carry-decision audit events stay. Forward again validates the V15 list.
     */
    @Test
    @Tag("AC-17")
    void AC17_r15SucceedsAfterValidationsRecordedTheV15FindingCodes() throws Exception {
        Login login = scratchDatabase("rb_findings");
        migrate(login, V15);
        JdbcClient su = JdbcClient.create(
                new Login(login.url(), DB.superuser().username(), DB.superuser().password()).dataSource());
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        UUID failed = UUID.randomUUID();
        UUID audit = UUID.randomUUID();
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    processed_at)
                values (:run, 'nist-sp-800-53-r5', 'rb-findings', :hash, 'oscal-catalog-json', 1, 'canonical/1',
                    :hash, 'SUCCEEDED', null, 1, now())""")
                .param("run", run).param("hash", "sha256:" + "1".repeat(64)).update();
        su.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", run).update();
        su.sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (:id, :d, 'VALIDATE', 'FAILED', 'reviewer', 'CATALOG_REVIEWER', now(),
                    array['CARRY_DECISION_MISSING', 'RULE_UNIT_AMBIGUOUS'])""")
                .param("id", failed).param("d", draft).update();
        su.sql("""
                insert into comply.catalog_audit_event (audit_id, actor_ref, action, target_type, target_ref,
                    target_version, outcome, occurred_at)
                values (:id, 'reviewer', 'catalog.carry_decision', 'rule_carry_decision', :d, :v, 'SUCCEEDED', now())""")
                .param("id", audit).param("d", draft.toString()).param("v", UUID.randomUUID().toString()).update();

        rollBack(login, V15);

        assertThat(constraintValidated(su)).as("V14 findings list after R15").isFalse();
        assertThat(su.sql("select count(*) from comply.review_decision where decision_id = :id").param("id", failed)
                .query(Integer.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> su.sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (gen_random_uuid(), :d, 'VALIDATE', 'FAILED', 'reviewer', 'CATALOG_REVIEWER', now(),
                    array['CARRY_DECISION_MISSING'])""").param("d", draft).update())
                .rootCause().hasMessageContaining("review_decision_findings_known");
        assertThat(su.sql("select to_regclass('comply.rule_carry_decision') is null").query(Boolean.class).single())
                .as("R15 drops the carry decision history").isTrue();
        assertThat(su.sql("select count(*) from comply.catalog_audit_event where audit_id = :id").param("id", audit)
                .query(Integer.class).single()).as("carry-decision audit events stay").isEqualTo(1);
        assertThat(su.sql("select max(version::int) from comply.flyway_schema_history where success")
                .query(Integer.class).single()).isEqualTo(V15 - 1);

        migrate(login, V15);
        assertThat(constraintValidated(su)).as("V15 findings list after forward again").isTrue();
    }

    /** R15 treats STALE_COPY as a V15 code: a stored row holding only it keeps the V14 list NOT VALID. */
    @Test
    @Tag("AC-17")
    void AC17_r15LeavesTheV14ListNotValidWhenOnlyStaleCopyWasRecorded() throws Exception {
        Login login = scratchDatabase("rb_stale_copy");
        migrate(login, V15);
        JdbcClient su = JdbcClient.create(
                new Login(login.url(), DB.superuser().username(), DB.superuser().password()).dataSource());
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    processed_at)
                values (:run, 'nist-sp-800-53-r5', 'rb-stale-copy', :hash, 'oscal-catalog-json', 1, 'canonical/1',
                    :hash, 'SUCCEEDED', null, 1, now())""")
                .param("run", run).param("hash", "sha256:" + "2".repeat(64)).update();
        su.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", run).update();
        su.sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (gen_random_uuid(), :d, 'VALIDATE', 'FAILED', 'reviewer', 'CATALOG_REVIEWER', now(),
                    array['STALE_COPY'])""")
                .param("d", draft).update();

        rollBack(login, V15);
        assertThat(constraintValidated(su)).as("V14 findings list after R15").isFalse();

        migrate(login, V15);
        assertThat(constraintValidated(su)).as("V15 findings list after forward again").isTrue();
    }

    /** R16 refuses once a publication stored a diff (spec §8); a backfilled diff does not block it. */
    @Test
    @Tag("RKG-21")
    void RKG21_r16RefusesAfterAPublicationDiffAndSucceedsWithOnlyBackfilledDiffs() throws Exception {
        Login login = scratchDatabase("rb_diff");
        migrate(login, LATEST);
        seed(login);
        JdbcClient su = JdbcClient.create(
                new Login(login.url(), DB.superuser().username(), DB.superuser().password()).dataSource());
        insertDiff(su, "BACKFILL", "1");

        rollBack(login, LATEST);
        assertThat(su.sql("select to_regclass('comply.catalog_diff') is null").query(Boolean.class).single())
                .as("R16 drops a backfilled diff").isTrue();

        migrate(login, LATEST);
        insertDiff(su, "PUBLISH", "2");
        assertThatThrownBy(() -> rollBack(login, LATEST)).hasMessageContaining("R16 refused");
        assertThat(su.sql("select to_regclass('comply.catalog_diff') is not null").query(Boolean.class).single())
                .as("the refused script changed nothing").isTrue();
        assertThat(su.sql("select count(*) from comply.catalog_diff where source = 'PUBLISH'")
                .query(Integer.class).single()).isEqualTo(1);
    }

    /** A catalog version, its ruleset version and one diff row, inserted as the superuser (exempt from the guard). */
    static void insertDiff(JdbcClient su, String source, String tag) {
        UUID run = UUID.randomUUID();
        UUID draft = UUID.randomUUID();
        String catalog = "catalog_2020_01_01_" + tag;
        String ruleset = "ruleset_2020_01_01_" + tag;
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    processed_at)
                values (:run, 'nist-sp-800-53-r5', :k, :hash, 'oscal-catalog-json', 1, 'canonical/1',
                    :hash, 'SUCCEEDED', null, 1, now())""")
                .param("run", run).param("k", "rb-diff-" + tag).param("hash", "sha256:" + tag.repeat(64)).update();
        su.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", run).update();
        su.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at) "
                + "values (:c, :d, null, 'rollback-it', now())").param("c", catalog).param("d", draft).update();
        su.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values (:r, :c, 0)").param("r", ruleset).param("c", catalog).update();
        su.sql("""
                insert into comply.catalog_diff (diff_id, to_catalog_version_id, from_catalog_version_id,
                    to_ruleset_version_id, from_ruleset_version_id, normalizer_version, content_hash, unit_added,
                    unit_removed, unit_text_changed, unit_format_only, unit_moved, rule_new, rule_carried,
                    rule_changed, rule_reaccepted, rule_retired, rule_not_carried, candidate_count, computed_at,
                    source)
                values (gen_random_uuid(), :c, null, :r, null, 1, :h, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, now(), :s)""")
                .param("c", catalog).param("r", ruleset).param("h", "sha256:" + "0".repeat(64)).param("s", source)
                .update();
    }

    static boolean constraintValidated(JdbcClient jdbc) {
        return jdbc.sql("""
                select convalidated from pg_constraint
                where conrelid = 'comply.review_decision'::regclass and conname = 'review_decision_findings_known'""")
                .query(Boolean.class).single();
    }

    @Test
    @Tag("AC-17")
    void AC17_everyMigrationSinceV6HasExactlyOneRollbackScriptWithTheSameDescription() throws Exception {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        for (int v = FIRST_ROLLED_BACK; v <= LATEST; v++) {
            Resource[] migrations = resolver.getResources("classpath:db/migration/V" + v + "__*.sql");
            Resource[] rollbacks = resolver.getResources("classpath:db/rollback/R" + v + "__*.sql");
            assertThat(migrations).as("V%d", v).hasSize(1);
            assertThat(rollbacks).as("R%d", v).hasSize(1);
            assertThat(rollbacks[0].getFilename().substring(1)).isEqualTo(migrations[0].getFilename().substring(1));
            String text = rollbacks[0].getContentAsString(StandardCharsets.UTF_8);
            assertThat(text).startsWith("-- implements: AC-17")
                    .contains("DELETE FROM comply.flyway_schema_history WHERE version = '" + v + "';")
                    .doesNotContainPattern("(?i)\\bDROP\\s+ROLE\\b")
                    .doesNotContainPattern("(?i)\\bALTER\\s+ROLE\\b");
        }
    }

    /** A new database in the shared container, owned so that the migrator login may create schema comply in it. */
    static Login scratchDatabase(String name) {
        JdbcClient root = JdbcClient.create(DB.superuser().dataSource());
        root.sql("DROP DATABASE IF EXISTS " + name).update();
        root.sql("CREATE DATABASE " + name).update();
        root.sql("GRANT CREATE ON DATABASE " + name + " TO " + DB.migrator().username()).update();
        String url = DB.migrator().url().replaceFirst("/[^/?]+(\\?|$)", "/" + name + "$1");
        assertThat(url).as("the scratch database URL differs from the shared one").isNotEqualTo(DB.migrator().url());
        return new Login(url, DB.migrator().username(), DB.migrator().password());
    }

    static void migrate(Login login, int version) {
        Flyway.configure()
                .dataSource(login.url(), login.username(), login.password())
                .schemas("comply")
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion(Integer.toString(version)))
                .load()
                .migrate();
    }

    static void rollBack(Login login, int version) throws Exception {
        Resource[] scripts = new PathMatchingResourcePatternResolver()
                .getResources("classpath:db/rollback/R" + version + "__*.sql");
        String sql = scripts[0].getContentAsString(StandardCharsets.UTF_8);
        try (Connection c = login.dataSource().getConnection()) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                s.execute(sql);
            }
            c.commit();
        }
    }

    /**
     * One tenant row, so the scripts run against a database that holds data. Tenant rows are under forced row-level
     * security, so the seed goes in as the container superuser, on the same database.
     */
    static void seed(Login login) {
        Login superuser = new Login(login.url(), DB.superuser().username(), DB.superuser().password());
        JdbcClient jdbc = JdbcClient.create(superuser.dataSource());
        jdbc.sql("insert into comply.tenant (tenant_id, status) values (:t, 'ACTIVE')")
                .param("t", UUID.randomUUID()).update();
    }

    static List<String> snapshot(Login login) {
        JdbcClient jdbc = JdbcClient.create(login.dataSource());
        List<String> rows = new ArrayList<>();
        for (String query : SNAPSHOT) {
            List<String> part = jdbc.sql(query).query(String.class).list();
            assertThat(part).as("snapshot query: %s", query).doesNotContainNull();
            rows.addAll(part);
        }
        Collections.sort(rows);
        return rows;
    }

    static final List<String> SNAPSHOT = List.of(
            """
            select 'column ' || table_name || '.' || column_name || ' ' || udt_name || ' null=' || is_nullable
                   || ' default=' || coalesce(column_default, '-')
              from information_schema.columns where table_schema = 'comply'""",
            """
            select 'constraint ' || coalesce(nullif(conrelid, 0)::regclass::text, contypid::regtype::text) || ' '
                   || conname || ' ' || pg_get_constraintdef(oid)
              from pg_constraint where connamespace = 'comply'::regnamespace""",
            "select 'index ' || indexname || ' ' || indexdef from pg_indexes where schemaname = 'comply'",
            """
            select 'trigger ' || tgrelid::regclass::text || ' ' || tgname || ' ' || pg_get_triggerdef(t.oid)
              from pg_trigger t join pg_class c on c.oid = t.tgrelid
             where not t.tgisinternal and c.relnamespace = 'comply'::regnamespace""",
            """
            select 'function ' || p.proname || '(' || pg_get_function_identity_arguments(p.oid) || ') '
                   || md5(pg_get_functiondef(p.oid)) || ' acl=' || coalesce(p.proacl::text, '-')
              from pg_proc p where p.pronamespace = 'comply'::regnamespace and p.prokind in ('f', 'p')""",
            """
            select 'policy ' || tablename || ' ' || policyname || ' ' || cmd || ' ' || roles::text || ' '
                   || coalesce(qual, '-') || ' ' || coalesce(with_check, '-')
              from pg_policies where schemaname = 'comply'""",
            """
            select 'relation ' || relname || ' kind=' || relkind::text || ' rls=' || relrowsecurity || ' force='
                   || relforcerowsecurity || ' acl=' || coalesce(relacl::text, '-')
              from pg_class where relnamespace = 'comply'::regnamespace and relkind in ('r', 'v', 'm', 'S', 'p')""",
            """
            select 'column-acl ' || c.relname || '.' || a.attname || ' ' || a.attacl::text
              from pg_attribute a join pg_class c on c.oid = a.attrelid
             where c.relnamespace = 'comply'::regnamespace and a.attacl is not null""",
            """
            select 'type ' || typname || ' ' || typtype::text || ' ' || format_type(typbasetype, typtypmod)
              from pg_type where typnamespace = 'comply'::regnamespace and typtype in ('d', 'e')""",
            """
            select 'enum ' || t.typname || ' ' || string_agg(e.enumlabel, ',' order by e.enumsortorder)
              from pg_enum e join pg_type t on t.oid = e.enumtypid
             where t.typnamespace = 'comply'::regnamespace group by t.typname""",
            "select 'schema-acl ' || coalesce(nspacl::text, '-') from pg_namespace where nspname = 'comply'",
            """
            select 'default-acl ' || defaclrole::regrole::text || ' ' || defaclobjtype::text || ' ' || defaclacl::text
              from pg_default_acl where defaclnamespace in (0, 'comply'::regnamespace)""",
            """
            select 'history ' || coalesce(version, '-') || ' ' || description from comply.flyway_schema_history
             where success""");
}
