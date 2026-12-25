package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.application.port.PublicationTx;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import java.util.function.UnaryOperator;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"NORM-15", "AC-06", "INV-03", "ING-19", "NORM-19", "NORM-17", "NORM-18", "TF-12"})
class JdbcPublicationRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final List<String> TABLES = List.of("catalog_version", "catalog_version_member", "ruleset_version",
            "catalog_version_status", "catalog_audit_event", "review_decision");
    static final List<String> WRITES = List.of("insertCatalogVersion", "insertMembers", "insertRulesetVersion", "audit",
            "appendStatus", "casPointer", "casDraft", "insertDecision");
    static final ReviewActor PUBLISHER = new ReviewActor("publisher-it", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final ReviewTelemetry DIRECT = (a, d, s, r, work) -> work.get();

    final PublisherPool pool = ReviewSeeds.publisherPool(DB.loginAs("publisher"));

    PublicationService service(UnaryOperator<PublicationTx> decorator) {
        return new PublicationService(new JdbcPublicationRepository(pool, decorator), DIRECT, Clock.systemUTC());
    }

    UUID approvedDraft() {
        UUID draft = SEEDS.nistDraft().draftId();
        SEEDS.approve(draft, "reviewer-it");
        return draft;
    }

    static Map<String, Long> counts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        TABLES.forEach(t -> counts.put(t, SEEDS.count(t)));
        return counts;
    }

    static Map<String, Object> pointer() {
        return DB.admin().sql("select catalog_version_id, version from comply.current_published").query().singleRow();
    }

    /** Wraps a transaction so the named method throws, or so every call waits at a barrier before it runs. */
    static UnaryOperator<PublicationTx> intercept(String method, Runnable before) {
        return tx -> (PublicationTx) Proxy.newProxyInstance(PublicationTx.class.getClassLoader(),
                new Class<?>[] {PublicationTx.class}, (proxy, m, args) -> {
                    if (m.getName().equals(method)) {
                        before.run();
                    }
                    try {
                        return m.invoke(tx, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    @Tag("NORM-17")
    @Tag("NORM-18")
    @Tag("TF-12")
    void NORM17_NORM18_TF12_publishStoresVersionsMembersStatusAuditAndDecision() {
        UUID first = approvedDraft();
        ReviewResult a = service(UnaryOperator.identity()).publish(first, PUBLISHER);
        UUID second = approvedDraft();
        ReviewResult b = service(UnaryOperator.identity()).publish(second, PUBLISHER);

        assertThat(b.catalogVersionId().value()).matches("catalog_\\d{4}_\\d{2}_\\d{2}_[1-9]\\d*");
        assertThat(b.rulesetVersionId()).isEqualTo(RulesetVersionId.boundTo(b.catalogVersionId()));
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("select previous_id from comply.catalog_version where catalog_version_id = :id")
                .param("id", b.catalogVersionId().value()).query(String.class).single()).isEqualTo(a.catalogVersionId().value());
        // Both seeds share one request (ReviewSeeds.REQUEST_KEY): the second run replaces the first as a member.
        List<UUID> membersA = admin.sql("select run_id from comply.catalog_version_member where catalog_version_id = :id")
                .param("id", a.catalogVersionId().value()).query(UUID.class).list();
        List<UUID> membersB = admin.sql("select run_id from comply.catalog_version_member where catalog_version_id = :id")
                .param("id", b.catalogVersionId().value()).query(UUID.class).list();
        UUID firstRun = admin.sql("select run_id from comply.catalog_draft where draft_id = :d").param("d", first)
                .query(UUID.class).single();
        UUID secondRun = admin.sql("select run_id from comply.catalog_draft where draft_id = :d").param("d", second)
                .query(UUID.class).single();
        assertThat(membersA).contains(firstRun);
        assertThat(membersB).hasSameSizeAs(membersA).contains(secondRun).doesNotContain(firstRun);
        // The seeds accept no rules. Other ITs' rules in the shared database are carried into b (RKG-01), so b holds
        // no rule of the seed runs, and its rule_count is its own rows.
        assertThat(admin.sql("select count(*) from comply.catalog_rule where ruleset_version_id = :id and run_id in (:a, :b)")
                .param("id", b.rulesetVersionId().value()).param("a", firstRun).param("b", secondRun)
                .query(Integer.class).single()).isZero();
        assertThat(admin.sql("select distinct origin from comply.catalog_rule where ruleset_version_id = :id")
                .param("id", b.rulesetVersionId().value()).query(String.class).list())
                .isSubsetOf("CARRIED_IDENTICAL");
        assertThat(admin.sql("select rule_count from comply.ruleset_version where ruleset_version_id = :id")
                .param("id", b.rulesetVersionId().value()).query(Integer.class).single())
                .isEqualTo(admin.sql("select count(*) from comply.catalog_rule where ruleset_version_id = :id")
                        .param("id", b.rulesetVersionId().value()).query(Integer.class).single());
        assertThat(admin.sql("select status from comply.catalog_version_status where catalog_version_id = :id order by status")
                .param("id", a.catalogVersionId().value()).query(String.class).list()).containsExactly("PUBLISHED", "SUPERSEDED");
        assertThat(admin.sql("""
                select actor_ref || '|' || action || '|' || target_type || '|' || target_version || '|' || outcome
                from comply.catalog_audit_event where target_ref = :id""")
                .param("id", b.catalogVersionId().value()).query(String.class).single())
                .isEqualTo("publisher-it|catalog.publish|catalog_version|" + b.rulesetVersionId().value() + "|SUCCEEDED");
        assertThat(admin.sql("select role from comply.review_decision where draft_id = :d and action = 'PUBLISH'")
                .param("d", second).query(String.class).single()).isEqualTo("CATALOG_PUBLISHER");
        assertThat(SEEDS.state(second)).isEqualTo("PUBLISHED");
        assertThat(SEEDS.state(first)).isEqualTo("PUBLISHED");
        assertThat(pointer().get("catalog_version_id")).isEqualTo(b.catalogVersionId().value());
    }

    @Test
    @Tag("NORM-15")
    @Tag("AC-06")
    @Tag("INV-03")
    void NORM15_AC06_INV03_aFailureAtAnyStepLeavesNoPartialPublication() {
        service(UnaryOperator.identity()).publish(approvedDraft(), PUBLISHER);
        for (String step : WRITES) {
            UUID draft = approvedDraft();
            Map<String, Long> before = counts();
            Map<String, Object> pointerBefore = pointer();

            assertThatThrownBy(() -> service(intercept(step, () -> {
                throw new IllegalStateException("injected");
            })).publish(draft, PUBLISHER)).as(step).isInstanceOf(IllegalStateException.class);

            assertThat(counts()).as(step).isEqualTo(before);
            assertThat(pointer()).as(step).isEqualTo(pointerBefore);
            assertThat(SEEDS.state(draft)).as(step).isEqualTo("HUMAN_APPROVED");
        }
    }

    @Test
    @Tag("ING-19")
    @Tag("NORM-19")
    void ING19_NORM19_concurrentPublishesCommitExactlyOnePointerAdvance() throws Exception {
        long versionBefore = (Long) pointer().get("version");
        UUID one = approvedDraft();
        UUID two = approvedDraft();
        CyclicBarrier bothAtThePointer = new CyclicBarrier(2);
        PublicationService racing = service(intercept("currentPointer", () -> {
            try {
                bothAtThePointer.await(10, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e.getClass().getSimpleName());
            }
        }));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<ReviewResult>> results = pool.invokeAll(List.of(
                    () -> racing.publish(one, PUBLISHER), () -> racing.publish(two, PUBLISHER)));
            List<Object> outcomes = new ArrayList<>();
            for (Future<ReviewResult> result : results) {
                try {
                    outcomes.add(result.get().state());
                } catch (ExecutionException e) {
                    outcomes.add(e.getCause() instanceof ReviewException r ? r.code() : e.getCause());
                }
            }
            assertThat(outcomes).containsExactlyInAnyOrder(DraftState.PUBLISHED, ReviewErrorCode.PUBLICATION_CONFLICT);
        } finally {
            pool.shutdownNow();
        }
        assertThat((Long) pointer().get("version")).isEqualTo(versionBefore + 1);
        assertThat(List.of(SEEDS.state(one), SEEDS.state(two))).containsExactlyInAnyOrder("PUBLISHED", "HUMAN_APPROVED");
    }
}
