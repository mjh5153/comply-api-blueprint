package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** RKG-0b through the real services and the shared test database (ScenarioWorld isolates each world). */
@Implements({"RKG-12", "RKG-13", "RKG-14"})
class JdbcCopyRunPublicationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    static List<UUID> members(ReviewResult r) {
        return DB.admin().sql("select run_id from comply.catalog_version_member where catalog_version_id = :c")
                .param("c", r.catalogVersionId().value()).query(UUID.class).list();
    }

    static UUID ruleRun(ReviewResult r, String storedLocator) {
        return DB.admin().sql("""
                        select run_id from comply.catalog_rule
                        where ruleset_version_id = :r and unit_locator = :l""")
                .param("r", r.rulesetVersionId().value()).param("l", storedLocator).query(UUID.class).single();
    }

    @Test
    @Tag("RKG-12")
    void RKG12_anIdenticalCopyStaysAMemberAndItsRuleMovesToTheCrawlerRun() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.released("a1");
        w.copyRun("c1", "demo", "a1", "nist:ac-1");
        w.propose("c1", "nist:ac-1", ScenarioWorld.baseline("HIGH"), "nist:ac-1");
        w.accept("c1", "nist:ac-1");
        ReviewResult c = w.released("c1");

        assertThat(w.ruleOrigins(c.rulesetVersionId().value())).containsExactly("nist:ac-1=ACCEPTED");
        assertThat(ruleRun(c, w.loc("nist:ac-1"))).as("V15: ACCEPTED binds to the draft's run").isEqualTo(w.runId("c1"));
        assertThat(members(c)).contains(w.runId("a1"), w.runId("c1"));

        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        ReviewResult a2 = w.released("a2");

        assertThat(w.ruleOrigins(a2.rulesetVersionId().value())).containsExactly("nist:ac-1=CARRIED_IDENTICAL");
        assertThat(ruleRun(a2, w.loc("nist:ac-1"))).isEqualTo(w.runId("a2"));
        assertThat(members(a2)).contains(w.runId("a2"), w.runId("c1")).doesNotContain(w.runId("a1"));

        // The look-back must not offer c1's or a1's older rule beside the carried one (no RULE_UNIT_AMBIGUOUS).
        w.run("b1", "part-b", ScenarioWorld.control("nist:sc-1", "Comms policy"));
        ReviewResult b = w.released("b1");

        assertThat(w.ruleOrigins(b.rulesetVersionId().value())).containsExactly("nist:ac-1=CARRIED_IDENTICAL");
        assertThat(ruleRun(b, w.loc("nist:ac-1"))).isEqualTo(w.runId("a2"));

        // No copy was stale in any of these publications, so none wrote a catalog.copy_dropped event.
        Integer dropped = DB.admin().sql("""
                        select count(*) from comply.catalog_audit_event
                        where action = 'catalog.copy_dropped' and target_version in (:versions)""")
                .param("versions", List.of(c.catalogVersionId().value(), a2.catalogVersionId().value(),
                        b.catalogVersionId().value()))
                .query(Integer.class).single();
        assertThat(dropped).isZero();
    }

    @Test
    @Tag("RKG-13")
    void RKG13_aStaleCopyDraftFailsValidationAndIsRefusedAtPublication() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.released("a1");
        w.copyRun("c1", "demo", "a1", "nist:ac-1");
        assertThat(w.validate("c1").outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);
        w.approve("c1");
        w.copyRun("c2", "rgw5-sample", "a1", "nist:ac-1");

        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy revised"));
        ReviewResult a2 = w.released("a2");

        assertThatThrownBy(() -> w.publish("c1")).isInstanceOfSatisfying(ReviewException.class,
                e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.PUBLICATION_CONFLICT));
        String current = DB.admin().sql("select catalog_version_id from comply.current_published")
                .query(String.class).single();
        assertThat(current).as("nothing published").isEqualTo(a2.catalogVersionId().value());

        ReviewResult v = w.validate("c2");
        assertThat(v.outcome()).isEqualTo(ReviewOutcome.FAILED);
        assertThat(v.findings()).containsExactly(FindingCode.STALE_COPY);
    }

    @Test
    @Tag("RKG-14")
    void RKG14_aCrawlerPublicationDropsAStaleCopyAndAuditsIt() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.released("a1");
        w.copyRun("c1", "demo", "a1", "nist:ac-1");
        ReviewResult c = w.released("c1");
        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy revised"));
        ReviewResult a2 = w.released("a2");

        assertThat(members(c)).as("history keeps the copy").contains(w.runId("c1"));
        assertThat(members(a2)).contains(w.runId("a2")).doesNotContain(w.runId("c1"));
        List<Map<String, Object>> events = DB.admin().sql("""
                        select target_type, target_version, outcome from comply.catalog_audit_event
                        where action = 'catalog.copy_dropped' and target_ref = :run""")
                .param("run", w.runId("c1").toString()).query().listOfRows();
        assertThat(events).singleElement().satisfies(e -> {
            assertThat(e.get("target_type")).isEqualTo("run");
            assertThat(e.get("target_version")).isEqualTo(a2.catalogVersionId().value());
            assertThat(e.get("outcome")).isEqualTo("SUCCEEDED");
        });
    }

    /** A pre-RKG-0b catalog version can hold a stale copy: the scan reader must return the crawler's text. */
    @Test
    @Tag("RKG-12")
    void RKG12_theRulesetReaderReturnsTheCrawlerTextWhenACopyDiffers() {
        JdbcClient su = JdbcClient.create(DB.superuser().dataSource());
        String tag = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String locator = "nist:rdr-" + tag;
        UUID crawler = seededRun(su, "nist-sp-800-53-r5", "rdr-" + tag, locator, "{\"title\": \"crawler\"}");
        UUID copy = seededRun(su, "copy-rdr" + tag, "demo", locator, "{\"title\": \"copy\"}");
        UUID draft = UUID.randomUUID();
        su.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", crawler).update();
        for (String state : List.of("VALIDATED", "HUMAN_APPROVED")) {
            su.sql("update comply.catalog_draft set state = :s, version = version + 1 where draft_id = :d")
                    .param("s", state).param("d", draft).update();
        }
        String catalog = "catalog_2001_01_01_" + (1 + Math.floorMod(tag.hashCode(), 1_000_000_000));
        su.sql("""
                insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                values (:c, :d, null, 'reader-test', timestamptz '2001-01-01 00:00:00+00')""")
                .param("c", catalog).param("d", draft).update();
        // V16: every superuser fixture version gets a matching empty ruleset and an all-zero diff, as the others do.
        String ruleset = io.github.mjh5153.comply.shared.domain.RulesetVersionId
                .boundTo(CatalogVersionId.of(catalog)).value();
        su.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values (:r, :c, 0)").param("r", ruleset).param("c", catalog).update();
        PublisherRuleGuardsIT.insertEmptyDiff(su, catalog, ruleset, null, null);
        // The copy is seeded and joined last, so a reader that keeps the last row per locator returns the copy.
        for (UUID member : List.of(crawler, copy)) {
            su.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:c, :r)")
                    .param("c", catalog).param("r", member).update();
        }
        su.sql("update comply.catalog_draft set state = 'PUBLISHED', version = version + 1 where draft_id = :d")
                .param("d", draft).update();

        Map<String, String> bodies = new JdbcPublishedRulesetReader(DB.loginAs("worker_rw").dataSource())
                .unitBodies(CatalogVersionId.of(catalog), List.of(locator));

        assertThat(bodies).containsOnlyKeys(locator);
        assertThat(bodies.get(locator)).contains("crawler");
    }

    static UUID seededRun(JdbcClient su, String source, String request, String locator, String body) {
        UUID run = UUID.randomUUID();
        su.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count, processed_at)
                values (:run, :source, :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :hash, 'SUCCEEDED',
                    null, 1, now())""")
                .param("run", run).param("source", source).param("request", request)
                .param("hash", "sha256:" + run.toString().replace("-", "").repeat(2)).update();
        su.sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (:run, :locator, null, 1, 'CONTROL', cast(:body as jsonb))""")
                .param("run", run).param("locator", locator).param("body", body).update();
        return run;
    }
}
