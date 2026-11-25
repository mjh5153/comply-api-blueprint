package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.normalization.domain.CatalogDraft;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.NormalizationRun;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.ParserVersion;
import io.github.mjh5153.comply.normalization.domain.ReuseKey;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourceId;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"INV-11", "INV-12", "REL-07", "DATA-40", "DATA-10", "NORM-03", "DATA-23", "TEST-15", "INV-15", "NORM-02",
        "FR-05"})
class JdbcNormalizationRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ContentHash REGISTRY = ContentHash.of("registry".getBytes(StandardCharsets.UTF_8));
    static final RecordedInstant PROCESSED = new RecordedInstant(Instant.parse("2026-11-23T09:15:00Z"));
    static final Instant EFFECTIVE = Instant.parse("2026-11-19T00:00:00Z");

    final JdbcNormalizationRepository repository =
            new JdbcNormalizationRepository(DB.loginAs("ingestion_rw").dataSource());
    final JdbcClient ingestion = JdbcClient.create(DB.loginAs("ingestion_rw").dataSource());

    static ContentHash freshHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
    }

    static NormalizedDocument document() {
        return new NormalizedDocument(List.of(
                new NormalizedUnit("ecfr:45/164", null, 1, UnitKind.PART, Map.of("title", "45", "part", "164")),
                new NormalizedUnit("ecfr:45/164/C/164.308", "ecfr:45/164", 1, UnitKind.SECTION,
                        Map.of("section", "164.308", "heading", "§ 164.308 Administrative safeguards."))),
                SourcePublishedTime.unknown("eCFR states no publication time"), SourceEffectiveTime.known(EFFECTIVE),
                NormalizedDocument.ECFR_EDITION_NOTE);
    }

    static NormalizationRun succeeded(SourceId source, ReuseKey key) {
        return NormalizationRun.succeeded(UUID.randomUUID(), source, "part-164", key, REGISTRY, document(), PROCESSED);
    }

    @Test
    @Tag("INV-11")
    @Tag("REL-07")
    @Tag("DATA-40")
    void INV11_REL07_DATA40_aSucceededKeyIsWrittenOnceAndABumpedVersionIsANewKey() {
        SourceId source = SourceChecks.freshSource();
        ReuseKey key = ReuseKey.current(freshHash(), ParserId.ECFR_FULL_XML);
        assertThat(repository.hasSucceeded(key)).isFalse();

        Optional<CatalogDraft> first = repository.recordSuccess(succeeded(source, key), document());
        Optional<CatalogDraft> second = repository.recordSuccess(succeeded(source, key), document());
        ReuseKey bumped = new ReuseKey(key.contentHash(), key.parserId(), new ParserVersion(2), key.schemaVersion());

        assertThat(first).isPresent();
        assertThat(second).as("the same key is never written twice").isEmpty();
        assertThat(repository.hasSucceeded(key)).isTrue();
        assertThat(repository.hasSucceeded(bumped)).isFalse();
        assertThat(repository.recordSuccess(succeeded(source, bumped), document())).isPresent();
        assertThat(DB.admin().sql("select count(*) from comply.normalization_run where source_id = :s")
                .param("s", source.value()).query(Long.class).single()).isEqualTo(2L);
        assertThat(DB.admin().sql("select count(*) from comply.normalized_unit u join comply.normalization_run r"
                + " using (run_id) where r.source_id = :s").param("s", source.value()).query(Long.class).single())
                .as("the losing write left no units").isEqualTo(4L);
    }

    @Test
    @Tag("INV-12")
    void INV12_runsAndUnitsRejectUpdateDeleteAndTruncate() {
        repository.recordSuccess(succeeded(SourceChecks.freshSource(), ReuseKey.current(freshHash(),
                ParserId.ECFR_FULL_XML)), document());

        for (String sql : List.of(
                "update comply.normalization_run set unit_count = 9",
                "delete from comply.normalization_run",
                "truncate comply.normalization_run cascade",
                "update comply.normalized_unit set ordinal = 9",
                "delete from comply.normalized_unit",
                "truncate comply.normalized_unit")) {
            assertThatThrownBy(() -> DB.admin().sql(sql).update()).as(sql)
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
        }
    }

    @Test
    @Tag("INV-12")
    void INV12_theRuntimeRoleCannotEvenAttemptToChangeContent() {
        for (String sql : List.of(
                "update comply.normalization_run set unit_count = 9",
                "delete from comply.normalized_unit",
                "update comply.catalog_draft set run_id = gen_random_uuid()",
                "delete from comply.catalog_draft")) {
            assertThatThrownBy(() -> ingestion.sql(sql).update()).as(sql)
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("permission denied");
        }
    }

    @Test
    @Tag("DATA-10")
    @Tag("NORM-03")
    void DATA10_NORM03_aDraftMovesByCompareAndSetAndNeverTouchesUnits() {
        NormalizationRun run = succeeded(SourceChecks.freshSource(), ReuseKey.current(freshHash(),
                ParserId.ECFR_FULL_XML));
        CatalogDraft draft = repository.recordSuccess(run, document()).orElseThrow();
        String unitsBefore = DB.admin().sql("select string_agg(body::text, '|' order by locator)"
                + " from comply.normalized_unit where run_id = :r").param("r", run.runId()).query(String.class).single();

        assertThat(draft.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(draft.version()).isZero();
        assertThat(draft.runId()).isEqualTo(run.runId());
        assertThat(repository.advanceDraft(draft.draftId(), 0, DraftState.DRAFT_PARSED, DraftState.PUBLISHED))
                .as("not an allowed move").isFalse();
        assertThat(repository.advanceDraft(draft.draftId(), 0, DraftState.DRAFT_PARSED, DraftState.VALIDATED))
                .isTrue();
        assertThat(repository.advanceDraft(draft.draftId(), 0, DraftState.VALIDATED, DraftState.HUMAN_APPROVED))
                .as("stale version").isFalse();
        assertThat(repository.advanceDraft(draft.draftId(), 1, DraftState.DRAFT_PARSED, DraftState.VALIDATED))
                .as("stale state").isFalse();
        assertThat(repository.draftFor(run.runId())).get()
                .satisfies(d -> {
                    assertThat(d.state()).isEqualTo(DraftState.VALIDATED);
                    assertThat(d.version()).isEqualTo(1L);
                });
        assertThat(DB.admin().sql("select string_agg(body::text, '|' order by locator)"
                + " from comply.normalized_unit where run_id = :r").param("r", run.runId()).query(String.class).single())
                .isEqualTo(unitsBefore);
        assertThatThrownBy(() -> DB.admin().sql("update comply.catalog_draft set run_id = gen_random_uuid()"
                + " where draft_id = :d").param("d", draft.draftId()).update())
                .rootCause().hasMessageContaining("catalog_draft identity is immutable");
        assertThatThrownBy(() -> DB.admin().sql("delete from comply.catalog_draft where draft_id = :d")
                .param("d", draft.draftId()).update()).rootCause().hasMessageContaining("append-only");
    }

    @Test
    @Tag("DATA-23")
    void DATA23_aRunLeadsToItsRawArtifactAndEachUnitToItsRunWithoutCopiedContent() {
        SourceId source = SourceChecks.freshSource();
        ContentHash hash = freshHash();
        NormalizationRun run = succeeded(source, ReuseKey.current(hash, ParserId.ECFR_FULL_XML));
        repository.recordSuccess(run, document());

        Map<String, Object> row = DB.admin().sql("""
                select source_id, request_key, content_hash, parser_id, parser_version, canonical_schema_version,
                  registry_hash, unit_count from comply.normalization_run where run_id = :r""")
                .param("r", run.runId()).query().singleRow();
        List<String> unitRuns = DB.admin().sql("select distinct run_id::text from comply.normalized_unit"
                + " where run_id = :r").param("r", run.runId()).query(String.class).list();
        List<String> runColumns = DB.admin().sql("""
                select column_name from information_schema.columns
                where table_schema = 'comply' and table_name = 'normalization_run'""").query(String.class).list();

        assertThat(row).containsEntry("source_id", source.value()).containsEntry("request_key", "part-164")
                .containsEntry("content_hash", hash.value()).containsEntry("parser_id", "ecfr-full-xml")
                .containsEntry("parser_version", 1).containsEntry("canonical_schema_version", "canonical/1")
                .containsEntry("registry_hash", REGISTRY.value()).containsEntry("unit_count", 2);
        assertThat(unitRuns).containsExactly(run.runId().toString());
        assertThat(runColumns).doesNotContain("body", "content", "bytes", "uri", "object_name");
    }

    @Test
    @Tag("TEST-15")
    @Tag("INV-15")
    @Tag("NORM-02")
    void TEST15_INV15_NORM02_sourceTimesAreStoredApartFromProcessingTimeAndUnknownStaysNull() {
        NormalizationRun run = succeeded(SourceChecks.freshSource(), ReuseKey.current(freshHash(),
                ParserId.ECFR_FULL_XML));
        NormalizationRun failed = NormalizationRun.failed(UUID.randomUUID(), SourceChecks.freshSource(), "part-164",
                ReuseKey.current(freshHash(), ParserId.ECFR_FULL_XML), REGISTRY, NormalizationFailure.PARSE_ERROR,
                PROCESSED);
        repository.recordSuccess(run, document());
        repository.recordFailure(failed);

        Map<String, Object> ok = DB.admin().sql("""
                select source_published, source_effective, edition_note, processed_at
                from comply.normalization_run where run_id = :r""").param("r", run.runId()).query().singleRow();
        Map<String, Object> bad = DB.admin().sql("""
                select status, failure_reason, unit_count, source_published, source_effective, processed_at
                from comply.normalization_run where run_id = :r""").param("r", failed.runId()).query().singleRow();

        assertThat(ok.get("source_published")).as("unknown is never filled from processing time").isNull();
        assertThat(((java.sql.Timestamp) ok.get("source_effective")).toInstant()).isEqualTo(EFFECTIVE);
        assertThat(((java.sql.Timestamp) ok.get("processed_at")).toInstant()).isEqualTo(PROCESSED.value());
        assertThat(ok.get("edition_note")).isEqualTo(NormalizedDocument.ECFR_EDITION_NOTE);
        assertThat(bad).containsEntry("status", "FAILED").containsEntry("failure_reason", "PARSE_ERROR")
                .containsEntry("unit_count", 0).containsEntry("source_published", null)
                .containsEntry("source_effective", null);
        assertThat(repository.draftFor(failed.runId())).as("a failed run has no draft").isEmpty();
    }

    @Test
    @Tag("FR-05")
    void FR05_theDatabaseRefusesRowsTheDomainWouldRefuse() {
        UUID runId = UUID.randomUUID();
        String insertRun = """
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                  parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                  processed_at)
                values (:r, 'it-schema', 'part-164', cast(:h as comply.content_hash), :parser, 1, 'canonical/1',
                  cast(:g as comply.content_hash), :status, :reason, :count, :at)""";

        assertThatThrownBy(() -> ingestion.sql(insertRun).param("r", runId).param("h", freshHash().value())
                .param("parser", "universal").param("g", REGISTRY.value()).param("status", "SUCCEEDED")
                .param("reason", null).param("count", 1).param("at", OffsetDateTime.now()).update())
                .rootCause().hasMessageContaining("normalization_run_parser_id_check");
        assertThatThrownBy(() -> ingestion.sql(insertRun).param("r", runId).param("h", freshHash().value())
                .param("parser", "ecfr-full-xml").param("g", REGISTRY.value()).param("status", "FAILED")
                .param("reason", null).param("count", 0).param("at", OffsetDateTime.now()).update())
                .rootCause().hasMessageContaining("normalization_run_reason_iff_failed");
        assertThatThrownBy(() -> ingestion.sql(insertRun).param("r", runId).param("h", freshHash().value())
                .param("parser", "ecfr-full-xml").param("g", REGISTRY.value()).param("status", "SUCCEEDED")
                .param("reason", null).param("count", 0).param("at", OffsetDateTime.now()).update())
                .rootCause().hasMessageContaining("normalization_run_units_match_status");
        assertThatThrownBy(() -> ingestion.sql("""
                insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                values (gen_random_uuid(), 'x', null, 1, 'CONTROL', '{}'::jsonb)""").update())
                .rootCause().hasMessageContaining("normalized_unit_run_id_fkey");
    }
}
