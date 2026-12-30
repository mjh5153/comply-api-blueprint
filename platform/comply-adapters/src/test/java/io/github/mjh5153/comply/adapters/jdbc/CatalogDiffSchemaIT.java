package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.PublisherRuleGuardsIT.Ids;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** V16 (RKG-1): the catalog diff tables are append-only, role-scoped, and every publisher-added version has a diff. */
@Implements({"RKG-16", "RKG-21"})
class CatalogDiffSchemaIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final List<String> TABLES = List.of("catalog_diff", "catalog_diff_unit", "catalog_diff_rule",
            "catalog_diff_candidate", "catalog_diff_run");
    /** Its own date keeps these ids apart from the other classes' versions in the shared database. */
    static final AtomicInteger SEQUENCE = new AtomicInteger(7_000);

    static Ids nextIds() {
        int n = SEQUENCE.incrementAndGet();
        return new Ids("catalog_2020_01_02_" + n, "ruleset_2020_01_02_" + n);
    }

    @Test
    @Tag("RKG-21")
    void RKG21_everyDiffTableRefusesUpdateDeleteAndTruncate() {
        JdbcClient su = DB.admin();
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        UUID run = PublisherRuleGuardsIT.normalizationRun(staged.draftId());
        Ids ids = nextIds();
        PublisherRuleGuardsIT.insertVersions(su, ids, staged.draftId(), 0);
        UUID diff = su.sql("select diff_id from comply.catalog_diff where to_catalog_version_id = :c")
                .param("c", ids.catalog()).query(UUID.class).single();
        String hash = "sha256:" + "0".repeat(64);
        su.sql("""
                insert into comply.catalog_diff_unit (diff_id, locator, change_kind, moved, reordered, after_run_id,
                    significance_reviewed)
                values (:d, 'nist:ac-1', 'ADDED', false, false, :run, false)""").param("d", diff).param("run", run)
                .update();
        su.sql("insert into comply.catalog_diff_rule (diff_id, unit_locator, rule_change) "
                + "values (:d, 'nist:ac-1', 'RETIRED')").param("d", diff).update();
        su.sql("""
                insert into comply.catalog_diff_candidate (diff_id, candidate_ordinal, candidate_kind,
                    removed_locators, added_locators, normalized_hash)
                values (:d, 0, 'RENUMBER', array['nist:ac-1'], array['nist:ac-2'], :h)""")
                .param("d", diff).param("h", hash).update();
        su.sql("insert into comply.catalog_diff_run (diff_id, side, run_id, source_id, request_key) "
                + "values (:d, 'AFTER', :run, 'nist-sp-800-53-r5', 'k')").param("d", diff).param("run", run).update();

        for (String table : TABLES) {
            assertRejected(() -> su.sql("update comply.%s set diff_id = diff_id".formatted(table)).update(), table);
            assertRejected(() -> su.sql("delete from comply.%s".formatted(table)).update(), table);
            assertRejected(() -> su.sql("truncate comply.%s cascade".formatted(table)).update(), table);
        }
        assertThat(su.sql("select count(*) from comply.catalog_diff where diff_id = :d").param("d", diff)
                .query(Integer.class).single()).isEqualTo(1);
    }

    private static void assertRejected(Runnable statement, String table) {
        assertThatThrownBy(statement::run).as(table).rootCause().isInstanceOf(SQLException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    @Tag("RKG-21")
    void RKG21_publisherInsertsAndReadsAndApiAndWorkerOnlyRead() {
        for (String table : TABLES) {
            assertThat(privileges(table, "publisher")).as(table + " publisher").containsExactly("INSERT", "SELECT");
            assertThat(privileges(table, "api_rw")).as(table + " api_rw").containsExactly("SELECT");
            assertThat(privileges(table, "worker_rw")).as(table + " worker_rw").containsExactly("SELECT");
        }
    }

    private static List<String> privileges(String table, String grantee) {
        return DB.admin().sql("""
                select privilege_type from information_schema.role_table_grants
                where table_schema = 'comply' and table_name = :t and grantee = :g order by privilege_type""")
                .param("t", table).param("g", grantee).query(String.class).list();
    }

    @Test
    @Tag("RKG-16")
    void RKG16_aPublisherCommitOfACatalogVersionWithoutADiffIsRefused() {
        DataSource publisher = DB.loginAs("publisher").dataSource();
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(publisher));
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        Ids without = nextIds();
        assertThatThrownBy(() -> tx.executeWithoutResult(s ->
                insertVersionsOnly(JdbcClient.create(publisher), without, staged.draftId())))
                .rootCause().hasMessageContaining("has no catalog_diff");
        assertThat(DB.admin().sql("select count(*) from comply.catalog_version where catalog_version_id = :c")
                .param("c", without.catalog()).query(Integer.class).single()).isZero();

        AgentSeeds.Staged other = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        Ids with = nextIds();
        tx.executeWithoutResult(s -> {
            JdbcClient jdbc = JdbcClient.create(publisher);
            insertVersionsOnly(jdbc, with, other.draftId());
            PublisherRuleGuardsIT.insertEmptyDiff(jdbc, with.catalog(), with.ruleset(), null, null);
        });
        assertThat(DB.admin().sql("select count(*) from comply.catalog_diff where to_catalog_version_id = :c")
                .param("c", with.catalog()).query(Integer.class).single()).isEqualTo(1);
    }

    private static void insertVersionsOnly(JdbcClient jdbc, Ids ids, UUID draft) {
        jdbc.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at) "
                + "values (:c, :d, null, 'diff-schema-it', now())").param("c", ids.catalog()).param("d", draft).update();
        jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values (:r, :c, 0)").param("r", ids.ruleset()).param("c", ids.catalog()).update();
    }
}
