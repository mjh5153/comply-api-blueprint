package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.CatalogDiff;
import io.github.mjh5153.comply.review.domain.DiffInputs;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** RKG-16: each publication stores its diff in its own transaction, through the real services. */
@Implements({"RKG-16", "RKG-17", "RKG-20"})
class JdbcCatalogDiffPublicationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewActor PUBLISHER = new ReviewActor("diff-publisher-it", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final ReviewTelemetry DIRECT = (a, d, s, r, work) -> work.get();

    static List<UUID> members(ReviewResult r) {
        return DB.admin().sql("select run_id from comply.catalog_version_member where catalog_version_id = :c "
                + "order by run_id").param("c", r.catalogVersionId().value()).query(UUID.class).list();
    }

    static Map<String, Object> diffRow(ReviewResult r) {
        return DB.admin().sql("select * from comply.catalog_diff where to_catalog_version_id = :c")
                .param("c", r.catalogVersionId().value()).query().singleRow();
    }

    static int unitRows(ReviewResult r, String kind, String likeLocator) {
        return DB.admin().sql("""
                        select count(*) from comply.catalog_diff_unit u join comply.catalog_diff d on d.diff_id = u.diff_id
                        where d.to_catalog_version_id = :c and u.change_kind = :k and u.locator like :l""")
                .param("c", r.catalogVersionId().value()).param("k", kind).param("l", likeLocator)
                .query(Integer.class).single();
    }

    /** Draft 1: ac-1 (with an accepted rule) and ac-2. Draft 2, same request: ac-2 reworded, ac-3 added. */
    record Published(ScenarioWorld w, ReviewResult first, ReviewResult second) {
    }

    static Published twoPublications() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"),
                ScenarioWorld.control("nist:ac-2", "Account management"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        ReviewResult first = w.released("a1");
        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"),
                ScenarioWorld.control("nist:ac-2", "Account management, revised"),
                ScenarioWorld.control("nist:ac-3", "Separation of duties"));
        ReviewResult second = w.released("a2");
        return new Published(w, first, second);
    }

    @Test
    @Tag("RKG-16")
    void RKG16_eachPublicationStoresOneDiffWhoseCountsMatchItsRows() {
        Published p = twoPublications();
        String like = p.w().loc("nist:") + "%";

        Map<String, Object> diff = diffRow(p.second());

        assertThat(diff.get("source")).isEqualTo("PUBLISH");
        assertThat(diff.get("from_catalog_version_id")).isEqualTo(p.first().catalogVersionId().value());
        assertThat(diff.get("to_ruleset_version_id")).isEqualTo(p.second().rulesetVersionId().value());
        assertThat(diff.get("from_ruleset_version_id")).isEqualTo(p.first().rulesetVersionId().value());
        assertThat(((Number) diff.get("unit_text_changed")).intValue()).isEqualTo(1)
                .isEqualTo(unitRows(p.second(), "TEXT_CHANGED", like));
        assertThat(((Number) diff.get("unit_added")).intValue()).isEqualTo(1)
                .isEqualTo(unitRows(p.second(), "ADDED", like));
        UUID afterRule = DB.admin().sql("select rule_id from comply.catalog_rule where ruleset_version_id = :r "
                + "and unit_locator = :l").param("r", p.second().rulesetVersionId().value())
                .param("l", p.w().loc("nist:ac-1")).query(UUID.class).single();
        Map<String, Object> rule = DB.admin().sql("""
                        select r.rule_change, r.after_rule_id from comply.catalog_diff_rule r
                        join comply.catalog_diff d on d.diff_id = r.diff_id
                        where d.to_catalog_version_id = :c and r.unit_locator = :l""")
                .param("c", p.second().catalogVersionId().value()).param("l", p.w().loc("nist:ac-1"))
                .query().singleRow();
        assertThat(rule.get("after_rule_id")).isEqualTo(afterRule);
        assertThat(rule.get("rule_change")).isEqualTo("CARRIED_IDENTICAL");
        Integer diffs = DB.admin().sql("select count(*) from comply.catalog_diff where to_catalog_version_id in (:a, :b)")
                .param("a", p.first().catalogVersionId().value()).param("b", p.second().catalogVersionId().value())
                .query(Integer.class).single();
        assertThat(diffs).isEqualTo(2);
    }

    @Test
    @Tag("RKG-16")
    @Tag("RKG-17")
    @Tag("RKG-20")
    void RKG16_theStoredDiffEqualsARecomputation() {
        Published p = twoPublications();

        StoredDiff stored = DiffData.stored(DB.admin(), p.second().catalogVersionId()).orElseThrow();
        DiffResult recomputed = CatalogDiff.compute(new DiffInputs(
                DiffData.side(DB.admin(), members(p.first())), DiffData.side(DB.admin(), members(p.second())),
                DiffData.rules(DB.admin(), p.first().rulesetVersionId()),
                DiffData.rules(DB.admin(), p.second().rulesetVersionId()), false, stored.header().computedAt()));

        assertThat(recomputed.contentHash()).isEqualTo(stored.result().contentHash());
        assertThat(stored.normalizerVersion()).isEqualTo(CatalogDiff.NORMALIZER_VERSION);
    }

    @Test
    @Tag("RKG-16")
    void RKG16_twoConcurrentPublicationsChainTheirDiffs() throws Exception {
        // Two requests of one world, so neither draft is stale against the other's publication.
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.run("b1", "part-b", ScenarioWorld.control("nist:sc-1", "Communications policy"));
        w.validate("a1");
        w.approve("a1");
        w.validate("b1");
        w.approve("b1");
        UUID one = w.draftId("a1");
        UUID two = w.draftId("b1");
        CyclicBarrier bothAtThePointer = new CyclicBarrier(2);
        PublicationService racing = new PublicationService(new JdbcPublicationRepository(
                ReviewSeeds.publisherPool(DB.loginAs("publisher")),
                JdbcPublicationRepositoryIT.intercept("currentPointer", () -> {
                    try {
                        bothAtThePointer.await(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e.getClass().getSimpleName());
                    }
                })), DIRECT, Clock.systemUTC());
        PublicationService plain = new PublicationService(
                new JdbcPublicationRepository(ReviewSeeds.publisherPool(DB.loginAs("publisher"))), DIRECT,
                Clock.systemUTC());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        ReviewResult winner = null;
        UUID loserDraft = null;
        try {
            List<Future<ReviewResult>> results = pool.invokeAll(List.of(
                    () -> racing.publish(one, PUBLISHER), () -> racing.publish(two, PUBLISHER)));
            for (int i = 0; i < 2; i++) {
                try {
                    winner = results.get(i).get();
                } catch (ExecutionException e) {
                    assertThat(e.getCause()).isInstanceOfSatisfying(ReviewException.class,
                            r -> assertThat(r.code()).isEqualTo(ReviewErrorCode.PUBLICATION_CONFLICT));
                    loserDraft = i == 0 ? one : two;
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(winner).isNotNull();
        assertThat(loserDraft).isNotNull();
        ReviewResult retried = plain.publish(loserDraft, PUBLISHER);
        assertThat(retried.state()).isEqualTo(DraftState.PUBLISHED);

        assertThat(diffRow(retried).get("from_catalog_version_id")).isEqualTo(winner.catalogVersionId().value());
        assertThat(diffRow(winner).get("to_catalog_version_id")).isEqualTo(winner.catalogVersionId().value());
    }
}
