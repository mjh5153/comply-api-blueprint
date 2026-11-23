package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.CheckHistory;
import io.github.mjh5153.comply.ingestion.domain.CheckOutcome;
import io.github.mjh5153.comply.ingestion.domain.SourceCheck;
import io.github.mjh5153.comply.ingestion.domain.StoredCheck;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * source_check rows. Inserts use ON CONFLICT DO NOTHING on the one-outcome-per-day key, so a second run that slipped
 * past the lock changes nothing (REL-01). A NULL source_stated_at is read back as unknown; it is never filled from
 * retrieved_at (DEC-TIME).
 */
@Implements({"ING-04", "ING-16", "REL-01", "DEC-TIME", "OBS-17", "OBS-18"})
public final class JdbcSourceCheckRepository implements SourceCheckRepository {
    private final JdbcClient jdbc;

    public JdbcSourceCheckRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public boolean hasCheck(SourceId sourceId, String requestKey, LocalDate scheduledDate) {
        return jdbc.sql("""
                select exists (select 1 from comply.source_check
                where source_id = :s and request_key = :k and scheduled_date = :d)""")
                .param("s", sourceId.value()).param("k", requestKey).param("d", scheduledDate)
                .query(Boolean.class).single();
    }

    @Override
    public Optional<StoredCheck> lastStored(SourceId sourceId, String requestKey) {
        return jdbc.sql("""
                select sha256, etag, last_modified, source_stated_at from comply.source_check
                where source_id = :s and request_key = :k and outcome = 'CHANGED_STORED'
                order by scheduled_date desc, finished_at desc limit 1""")
                .param("s", sourceId.value()).param("k", requestKey)
                .query((rs, n) -> {
                    OffsetDateTime stated = rs.getObject("source_stated_at", OffsetDateTime.class);
                    return new StoredCheck(ContentHash.parse(rs.getString("sha256")), rs.getString("etag"),
                            rs.getString("last_modified"), stated == null
                                    ? SourcePublishedTime.unknown("not stated by the source")
                                    : SourcePublishedTime.known(stated.toInstant()));
                })
                .optional();
    }

    @Override
    public boolean record(SourceCheck c) {
        return jdbc.sql("""
                insert into comply.source_check (id, source_id, request_key, scheduled_date, request_uri, outcome,
                  failure_class, failure_detail, sha256, bytes, http_status, etag, last_modified, attempts,
                  registry_hash, retrieved_at, source_stated_at, started_at, finished_at)
                values (:id, :s, :k, :d, :uri, :outcome, :failureClass, :detail, cast(:sha as comply.content_hash),
                  :bytes, :status, :etag, :lastModified, :attempts, cast(:registry as comply.content_hash),
                  :retrieved, :stated, :started, :finished)
                on conflict (source_id, request_key, scheduled_date) do nothing""")
                .param("id", UUID.randomUUID())
                .param("s", c.sourceId().value())
                .param("k", c.requestKey())
                .param("d", c.scheduledDate())
                .param("uri", c.requestUri().toString())
                .param("outcome", c.outcome().name())
                .param("failureClass", c.failureClass() == null ? null : c.failureClass().name())
                .param("detail", c.failureDetail())
                .param("sha", c.sha256() == null ? null : c.sha256().value())
                .param("bytes", c.bytes())
                .param("status", c.httpStatus())
                .param("etag", c.etag())
                .param("lastModified", c.lastModified())
                .param("attempts", c.attempts())
                .param("registry", c.registryHash().value())
                .param("retrieved", utc(c.retrievedAt()))
                .param("stated", c.sourceStatedAt().value() instanceof KnownOrUnknown.Known<Instant> known
                        ? known.value().atOffset(ZoneOffset.UTC) : null)
                .param("started", utc(c.startedAt()))
                .param("finished", utc(c.finishedAt()))
                .update() == 1;
    }

    @Override
    public CheckHistory history(SourceId sourceId, String requestKey) {
        return jdbc.sql("""
                with last_ok as (
                  select max(scheduled_date) as day, max(finished_at) as at from comply.source_check
                  where source_id = :s and request_key = :k and outcome <> :failed)
                select (select at from last_ok) as last_ok_at,
                  (select count(*) from comply.source_check
                   where source_id = :s and request_key = :k and outcome = :failed
                     and scheduled_date > coalesce((select day from last_ok), date '0001-01-01')) as failures""")
                .param("s", sourceId.value()).param("k", requestKey).param("failed", CheckOutcome.FAILED.name())
                .query((rs, n) -> {
                    OffsetDateTime lastOk = rs.getObject("last_ok_at", OffsetDateTime.class);
                    return new CheckHistory(lastOk == null ? null : lastOk.toInstant(), rs.getInt("failures"));
                })
                .single();
    }

    private static OffsetDateTime utc(RecordedInstant instant) {
        return instant.value().atOffset(ZoneOffset.UTC);
    }
}
