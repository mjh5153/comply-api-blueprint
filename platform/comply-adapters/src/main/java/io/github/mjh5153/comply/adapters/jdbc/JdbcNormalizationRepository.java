package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.CanonicalJson;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.KnownOrUnknown;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Normalization runs, units and drafts. A success is one transaction; a second success for the same reuse key hits
 * the unique partial index with ON CONFLICT DO NOTHING and writes nothing (INV-11, REL-07). Unknown source times are
 * stored as SQL NULL and never filled from processed_at (NORM-02, INV-15). Drafts change only by compare-and-set on
 * version (DATA-10, NORM-03).
 */
@Implements({"INV-11", "REL-07", "DATA-40", "DATA-10", "NORM-03", "DATA-23", "NORM-02", "INV-15", "TEST-15"})
public final class JdbcNormalizationRepository implements NormalizationRepository {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcNormalizationRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Override
    public boolean hasSucceeded(ReuseKey key) {
        return jdbc.sql("""
                select exists (select 1 from comply.normalization_run
                where content_hash = :h and parser_id = :p and parser_version = :v
                  and canonical_schema_version = :c and status = 'SUCCEEDED')""")
                .param("h", key.contentHash().value()).param("p", key.parserId().wireName())
                .param("v", key.parserVersion().value()).param("c", key.schemaVersion().value())
                .query(Boolean.class).single();
    }

    @Override
    public Optional<CatalogDraft> recordSuccess(NormalizationRun run, NormalizedDocument document) {
        return transactions.execute(status -> {
            if (insertRun(run) == 0) {
                return Optional.<CatalogDraft>empty();
            }
            for (NormalizedUnit unit : document.units()) {
                jdbc.sql("""
                        insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                        values (:r, :l, :p, :o, :k, cast(:b as jsonb))""")
                        .param("r", run.runId()).param("l", unit.locator()).param("p", unit.parentLocator())
                        .param("o", unit.ordinal()).param("k", unit.kind().name())
                        .param("b", CanonicalJson.compact(unit.body()))
                        .update();
            }
            CatalogDraft draft = new CatalogDraft(UUID.randomUUID(), run.runId(), DraftState.DRAFT_PARSED, 0,
                    run.processedAt());
            jdbc.sql("""
                    insert into comply.catalog_draft (draft_id, run_id, state, version, created_at)
                    values (:d, :r, :s, :v, :at)""")
                    .param("d", draft.draftId()).param("r", draft.runId()).param("s", draft.state().name())
                    .param("v", draft.version()).param("at", utc(draft.createdAt().value()))
                    .update();
            return Optional.of(draft);
        });
    }

    @Override
    public void recordFailure(NormalizationRun run) {
        insertRun(run);
    }

    @Override
    public boolean advanceDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        if (!from.canMoveTo(to)) {
            return false;
        }
        return jdbc.sql("""
                update comply.catalog_draft set state = :to, version = version + 1
                where draft_id = :d and version = :v and state = :from""")
                .param("to", to.name()).param("d", draftId).param("v", expectedVersion).param("from", from.name())
                .update() == 1;
    }

    @Override
    public Optional<CatalogDraft> draftFor(UUID runId) {
        return jdbc.sql("select draft_id, run_id, state, version, created_at from comply.catalog_draft"
                + " where run_id = :r")
                .param("r", runId)
                .query((rs, n) -> new CatalogDraft(rs.getObject("draft_id", UUID.class),
                        rs.getObject("run_id", UUID.class), DraftState.valueOf(rs.getString("state")),
                        rs.getLong("version"),
                        new RecordedInstant(rs.getObject("created_at", OffsetDateTime.class).toInstant())))
                .optional();
    }

    private int insertRun(NormalizationRun run) {
        return jdbc.sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                  parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                  source_published, source_effective, edition_note, processed_at)
                values (:id, :s, :k, cast(:h as comply.content_hash), :p, :v, :c,
                  cast(:g as comply.content_hash), :status, :reason, :count, :published, :effective, :note, :at)
                on conflict (content_hash, parser_id, parser_version, canonical_schema_version)
                  where status = 'SUCCEEDED' do nothing""")
                .param("id", run.runId())
                .param("s", run.sourceId().value())
                .param("k", run.requestKey())
                .param("h", run.key().contentHash().value())
                .param("p", run.key().parserId().wireName())
                .param("v", run.key().parserVersion().value())
                .param("c", run.key().schemaVersion().value())
                .param("g", run.registryHash().value())
                .param("status", run.status().name())
                .param("reason", run.failureReason() == null ? null : run.failureReason().name())
                .param("count", run.unitCount())
                .param("published", known(run.sourcePublished().value()))
                .param("effective", known(run.sourceEffective().value()))
                .param("note", run.editionNote())
                .param("at", utc(run.processedAt().value()))
                .update();
    }

    private static OffsetDateTime known(KnownOrUnknown<Instant> value) {
        return value instanceof KnownOrUnknown.Known<Instant> known ? utc(known.value()) : null;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
