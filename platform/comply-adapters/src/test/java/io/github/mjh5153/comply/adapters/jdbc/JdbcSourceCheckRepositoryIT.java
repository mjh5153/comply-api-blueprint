package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"ING-04", "ING-16", "REL-01", "DEC-TIME", "OBS-17", "OBS-18"})
class JdbcSourceCheckRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);

    DataSource ingestion;
    JdbcSourceCheckRepository repository;
    SourceId source;

    @BeforeEach
    void setUp() {
        ingestion = DB.loginAs("ingestion_rw").dataSource();
        repository = new JdbcSourceCheckRepository(ingestion);
        source = SourceChecks.freshSource();
    }

    @Test
    @Tag("ING-04")
    @Tag("REL-01")
    void ING04_REL01_oneOutcomePerRequestAndDayAndASecondRecordChangesNothing() {
        assertThat(repository.hasCheck(source, "part-164", DAY)).isFalse();
        assertThat(repository.record(SourceChecks.failed(source, DAY))).isTrue();
        assertThat(repository.hasCheck(source, "part-164", DAY)).isTrue();
        assertThat(repository.hasCheck(source, "part-160", DAY)).isFalse();
        assertThat(repository.hasCheck(source, "part-164", DAY.plusDays(1))).isFalse();

        assertThat(repository.record(SourceChecks.stored(source, DAY, "<x/>", "\"v1\"", SourceChecks.stated(
                "2026-10-01T00:00:00Z")))).as("same request and day").isFalse();
        assertThat(JdbcClient.create(ingestion).sql("select outcome from comply.source_check where source_id = :s")
                .param("s", source.value()).query(String.class).list()).containsExactly("FAILED");
    }

    @Test
    @Tag("ING-16")
    void ING16_lastStoredIsTheLatestChangedStoredCheckAndIgnoresLaterUnchangedOrFailedChecks() {
        assertThat(repository.lastStored(source, "part-164")).isEmpty();
        repository.record(SourceChecks.stored(source, DAY.minusDays(3), "<old/>", "\"v1\"",
                SourceChecks.stated("2026-09-01T00:00:00Z")));
        repository.record(SourceChecks.stored(source, DAY.minusDays(2), "<new/>", "\"v2\"",
                SourceChecks.stated("2026-10-01T00:00:00Z")));
        repository.record(SourceChecks.unchanged(source, DAY.minusDays(1)));
        repository.record(SourceChecks.failed(source, DAY));

        StoredCheck last = repository.lastStored(source, "part-164").orElseThrow();
        assertThat(last.sha256()).isEqualTo(ContentHash.of("<new/>".getBytes(StandardCharsets.UTF_8)));
        assertThat(last.etag()).isEqualTo("\"v2\"");
        assertThat(last.lastModified()).isEqualTo("Thu, 01 Oct 2026 00:00:00 GMT");
        assertThat(last.sourceStatedAt()).isEqualTo(SourceChecks.stated("2026-10-01T00:00:00Z"));
    }

    @Test
    @Tag("DEC-TIME")
    void DECTIME_anUnstatedSourceTimeIsStoredAsNullAndNeverCopiedFromRetrievedAt() {
        repository.record(SourceChecks.stored(source, DAY, "<x/>", null,
                SourcePublishedTime.unknown("source states no date")));

        var row = JdbcClient.create(ingestion).sql(
                "select source_stated_at, retrieved_at from comply.source_check where source_id = :s")
                .param("s", source.value()).query().singleRow();
        assertThat(row.get("source_stated_at")).isNull();
        assertThat(row.get("retrieved_at")).isNotNull();
        assertThat(repository.lastStored(source, "part-164").orElseThrow().sourceStatedAt().value())
                .isInstanceOf(KnownOrUnknown.Unknown.class);
    }

    @Test
    @Tag("OBS-17")
    @Tag("OBS-18")
    void OBS17_OBS18_historyCountsFailuresSinceTheLastNonFailedCheck() {
        assertThat(repository.history(source, "part-164")).isEqualTo(new CheckHistory(null, 0));
        repository.record(SourceChecks.failed(source, DAY.minusDays(4)));
        repository.record(SourceChecks.unchanged(source, DAY.minusDays(3)));
        repository.record(SourceChecks.failed(source, DAY.minusDays(2)));
        repository.record(SourceChecks.failed(source, DAY.minusDays(1)));

        CheckHistory history = repository.history(source, "part-164");
        assertThat(history.consecutiveFailures()).isEqualTo(2);
        assertThat(history.lastNonFailedAt()).isEqualTo(DAY.minusDays(3).atTime(8, 0).toInstant(ZoneOffset.UTC));
    }

    @Test
    @Tag("REL-01")
    void REL01_rowsAreInsertOnlyForTheIngestionRoleAndInvisibleToTenantRoles() {
        repository.record(SourceChecks.failed(source, DAY));
        JdbcClient asIngestion = JdbcClient.create(ingestion);

        assertThatThrownBy(() -> asIngestion.sql("update comply.source_check set attempts = 9 where source_id = :s")
                .param("s", source.value()).update()).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> asIngestion.sql("delete from comply.source_check where source_id = :s")
                .param("s", source.value()).update()).isInstanceOf(DataAccessException.class);
        for (String role : new String[] {"worker_rw", "publisher"}) {
            JdbcClient other = JdbcClient.create(DB.loginAs(role).dataSource());
            assertThatThrownBy(() -> other.sql("select count(*) from comply.source_check").query(Long.class).single())
                    .as(role).isInstanceOf(DataAccessException.class).rootCause()
                    .hasMessageContaining("permission denied for table source_check");
        }
        // V11 (GCP-12) grants api_rw read access to three columns only, for the source-freshness gauge.
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());
        assertThatThrownBy(() -> api.sql("select attempts from comply.source_check").query(Long.class).list())
                .isInstanceOf(DataAccessException.class).rootCause()
                .hasMessageContaining("permission denied for table source_check");
        assertThatThrownBy(() -> api.sql("select * from comply.source_check").query().listOfRows())
                .isInstanceOf(DataAccessException.class);
        assertThat(api.sql("select source_id, outcome, finished_at from comply.source_check").query().listOfRows())
                .isNotNull();
        // The grant is pinned exactly: every column of the table is checked, so a later column or a table-level
        // grant to api_rw fails here.
        java.util.List<String> columns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'source_check'""").query(String.class).list();
        java.util.List<String> readable = columns.stream().filter(c -> DB.admin()
                .sql("select has_column_privilege('api_rw', 'comply.source_check', :c, 'SELECT')")
                .param("c", c).query(Boolean.class).single()).toList();
        assertThat(readable).containsExactlyInAnyOrder("source_id", "outcome", "finished_at");
        for (String privilege : new String[] {"INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER"}) {
            assertThat(DB.admin().sql("select has_table_privilege('api_rw', 'comply.source_check', :p)")
                    .param("p", privilege).query(Boolean.class).single()).as(privilege).isFalse();
        }
        for (String c : columns) {
            for (String privilege : new String[] {"INSERT", "UPDATE"}) {
                assertThat(DB.admin().sql("select has_column_privilege('api_rw', 'comply.source_check', :c, :p)")
                        .param("c", c).param("p", privilege).query(Boolean.class).single())
                        .as(privilege + " " + c).isFalse();
            }
        }
    }
}
