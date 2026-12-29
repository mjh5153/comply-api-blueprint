package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.application.CatalogDiffService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewResult;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * RKG-23 / RKG-20: the backfill over real tables. A version with no diff only exists here because the test makes one:
 * it publishes two versions through the real service, then, as the superuser with triggers off for that one
 * transaction (session_replication_role = replica), removes those versions' diffs, removes one rule from the second
 * ruleset, and dates both versions before V15's install.
 */
@Implements({"RKG-20", "RKG-23"})
class CatalogDiffBackfillIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewActor PUBLISHER = new ReviewActor("backfill-it",
            Set.of(io.github.mjh5153.comply.review.domain.ReviewRole.CATALOG_PUBLISHER));
    static final CatalogDiffService SERVICE = new CatalogDiffService(
            new JdbcReviewRepository(DB.loginAs("api_rw").dataSource(), new NetworkntCanonicalValidator()),
            new JdbcCatalogDiffReadRepository(DB.loginAs("api_rw").dataSource()),
            new JdbcPublicationRepository(ReviewSeeds.publisherPool(DB.loginAs("publisher"))), Clock.systemUTC());

    record Legacy(ScenarioWorld w, ReviewResult first, ReviewResult second, String missingLocator) {
    }

    /** Draft 1 holds rules on ac-1 and ac-2; draft 2 (same request) carries both. Then ac-2's rule is removed from v2. */
    static Legacy legacyPair() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"),
                ScenarioWorld.control("nist:ac-2", "Account management"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        w.propose("a1", "nist:ac-2", ScenarioWorld.baseline("LOW"), "nist:ac-2");
        w.accept("a1", "nist:ac-2");
        ReviewResult first = w.released("a1");
        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"),
                ScenarioWorld.control("nist:ac-2", "Account management"));
        ReviewResult second = w.released("a2");
        String missing = w.loc("nist:ac-2");

        DataSource su = DB.superuser().dataSource();
        new TransactionTemplate(new DataSourceTransactionManager(su)).executeWithoutResult(tx -> {
            JdbcClient jdbc = JdbcClient.create(su);
            jdbc.sql("set local session_replication_role = replica").update();
            for (ReviewResult r : List.of(first, second)) {
                String v = r.catalogVersionId().value();
                for (String child : List.of("catalog_diff_unit", "catalog_diff_rule", "catalog_diff_candidate",
                        "catalog_diff_run")) {
                    jdbc.sql("delete from comply." + child + " where diff_id in (select diff_id from comply.catalog_diff "
                            + "where to_catalog_version_id = :v)").param("v", v).update();
                }
                jdbc.sql("delete from comply.catalog_diff where to_catalog_version_id = :v").param("v", v).update();
            }
            jdbc.sql("delete from comply.catalog_rule where ruleset_version_id = :r and unit_locator = :l")
                    .param("r", second.rulesetVersionId().value()).param("l", missing).update();
            jdbc.sql("update comply.ruleset_version set rule_count = rule_count - 1 where ruleset_version_id = :r")
                    .param("r", second.rulesetVersionId().value()).update();
            // Before V15's install: the first an hour before it, the second a minute later, so the order is fixed.
            jdbc.sql("""
                    update comply.catalog_version set published_at =
                        (select installed_on from comply.flyway_schema_history where version = '15')
                        - interval '1 hour' + (case when catalog_version_id = :second then interval '1 minute'
                                                    else interval '0' end)
                    where catalog_version_id in (:first, :second)""")
                    .param("first", first.catalogVersionId().value()).param("second", second.catalogVersionId().value())
                    .update();
        });
        return new Legacy(w, first, second, missing);
    }

    static int backfillDiffs(ReviewResult r) {
        return DB.admin().sql("select count(*) from comply.catalog_diff where to_catalog_version_id = :v "
                + "and source = 'BACKFILL'").param("v", r.catalogVersionId().value()).query(Integer.class).single();
    }

    @Test
    @Tag("RKG-23")
    void RKG23_backfillIsIdempotent() {
        Legacy p = legacyPair();

        int first = SERVICE.backfill(PUBLISHER);
        assertThat(first).isGreaterThanOrEqualTo(2);
        assertThat(backfillDiffs(p.first())).isEqualTo(1);
        assertThat(backfillDiffs(p.second())).isEqualTo(1);

        SERVICE.backfill(PUBLISHER);
        assertThat(backfillDiffs(p.first())).isEqualTo(1);
        assertThat(backfillDiffs(p.second())).isEqualTo(1);
        assertThat(DB.admin().sql("select count(*) from comply.catalog_diff where to_catalog_version_id in (:a, :b)")
                .param("a", p.first().catalogVersionId().value()).param("b", p.second().catalogVersionId().value())
                .query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    @Tag("RKG-20")
    void RKG20_aPreV15PairLabelsAMissingRuleNotCarried() {
        Legacy p = legacyPair();

        SERVICE.backfill(PUBLISHER);

        List<String> changes = DB.admin().sql("""
                select r.rule_change from comply.catalog_diff_rule r join comply.catalog_diff d on d.diff_id = r.diff_id
                where d.to_catalog_version_id = :v and r.unit_locator = :l""")
                .param("v", p.second().catalogVersionId().value()).param("l", p.missingLocator())
                .query(String.class).list();
        assertThat(changes).containsExactly("NOT_CARRIED");
        assertThat(DB.admin().sql("""
                select count(*) from comply.catalog_diff_rule r join comply.catalog_diff d on d.diff_id = r.diff_id
                where d.to_catalog_version_id = :v and r.rule_change = 'RETIRED'""")
                .param("v", p.second().catalogVersionId().value()).query(Integer.class).single()).isZero();
    }

    @Test
    @Tag("RKG-23")
    void RKG23_eachCallWritesOneAuditEvent() {
        legacyPair();
        long before = audits();

        int written = SERVICE.backfill(PUBLISHER);
        assertThat(audits()).isEqualTo(before + 1);
        assertThat(DB.admin().sql("""
                select target_version from comply.catalog_audit_event where action = 'catalog.diff_backfill'
                order by occurred_at desc, audit_id desc limit 1""").query(String.class).single())
                .isEqualTo(String.valueOf(written));

        int again = SERVICE.backfill(PUBLISHER);
        assertThat(audits()).isEqualTo(before + 2);
        assertThat(DB.admin().sql("""
                select target_version from comply.catalog_audit_event where action = 'catalog.diff_backfill'
                order by occurred_at desc, audit_id desc limit 1""").query(String.class).single())
                .isEqualTo(String.valueOf(again));
    }

    static long audits() {
        return DB.admin().sql("select count(*) from comply.catalog_audit_event where action = 'catalog.diff_backfill'")
                .query(Long.class).single();
    }
}
