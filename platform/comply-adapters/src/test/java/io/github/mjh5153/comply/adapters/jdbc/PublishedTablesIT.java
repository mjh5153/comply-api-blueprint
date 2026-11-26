package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.application.PublicationService;
import io.github.mjh5153.comply.review.application.ReviewActor;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Implements({"DATA-11", "INV-01", "AGT-29"})
class PublishedTablesIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final List<String> PUBLISHED = List.of("catalog_version", "catalog_version_member", "ruleset_version",
            "catalog_version_status");

    /** Publishes one draft through the real service and repository, so every published table has a row. */
    static ReviewResult publishOne() {
        ReviewSeeds.Seeded seeded = SEEDS.nistDraft();
        SEEDS.approve(seeded.draftId(), "reviewer-it");
        PublisherPool pool = ReviewSeeds.publisherPool(DB.loginAs("publisher"));
        return new PublicationService(new JdbcPublicationRepository(pool), (a, d, s, r, work) -> work.get(),
                Clock.systemUTC()).publish(seeded.draftId(), new ReviewActor("publisher-it", Set.of(ReviewRole.CATALOG_PUBLISHER)));
    }

    static void assertRejected(JdbcClient jdbc, String sql) {
        assertThatThrownBy(() -> jdbc.sql(sql).update()).as(sql).isInstanceOf(DataAccessException.class);
    }

    @Test
    @Tag("DATA-11")
    @Tag("INV-01")
    void DATA11_INV01_publishedRowsRejectUpdateDeleteAndTruncateEvenForTheSuperuser() {
        String id = publishOne().catalogVersionId().value();
        JdbcClient admin = DB.admin();

        for (String table : PUBLISHED) {
            assertRejected(admin, "update comply." + table + " set catalog_version_id = catalog_version_id where catalog_version_id = '" + id + "'");
            assertRejected(admin, "delete from comply." + table + " where catalog_version_id = '" + id + "'");
            assertRejected(admin, "truncate comply." + table + " cascade");
        }
        assertRejected(admin, "delete from comply.current_published");
        assertRejected(admin, "truncate comply.current_published");
        assertRejected(admin, "insert into comply.current_published (singleton, version) values (true, 0)");
        assertRejected(admin, "update comply.current_published set version = version");
        assertRejected(admin, "update comply.current_published set version = version + 2");
        assertThat(admin.sql("select catalog_version_id from comply.current_published").query(String.class).single())
                .isEqualTo(id);
    }

    @Test
    @Tag("AGT-29")
    void AGT29_onlyThePublisherRoleCanWritePublishedTablesOrMoveThePointer() {
        String id = publishOne().catalogVersionId().value();
        String insertStatus = "insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) values ('"
                + id + "', 'SUPERSEDED', now())";
        String movePointer = "update comply.current_published set version = version + 1";

        for (String role : List.of("api_rw", "worker_rw", "ingestion_rw")) {
            JdbcClient jdbc = JdbcClient.create(DB.loginAs(role).dataSource());
            assertThatThrownBy(() -> jdbc.sql(insertStatus).update()).as(role)
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
            assertThatThrownBy(() -> jdbc.sql(movePointer).update()).as(role)
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
        }

        DataSource publisher = DB.loginAs("publisher").dataSource();
        TransactionTemplate rollback = new TransactionTemplate(new DataSourceTransactionManager(publisher));
        rollback.executeWithoutResult(status -> {
            JdbcClient jdbc = JdbcClient.create(publisher);
            assertThat(jdbc.sql(insertStatus).update()).isEqualTo(1);
            assertThat(jdbc.sql(movePointer).update()).isEqualTo(1);
            status.setRollbackOnly();
        });
        assertThat(DB.admin().sql("select count(*) from comply.catalog_version_status where catalog_version_id = :id and status = 'SUPERSEDED'")
                .param("id", id).query(Long.class).single()).isZero();
    }
}
