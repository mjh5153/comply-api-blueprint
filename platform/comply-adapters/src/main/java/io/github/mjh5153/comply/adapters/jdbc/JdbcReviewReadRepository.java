package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ReviewReadRepository;
import io.github.mjh5153.comply.review.application.read.CitedUnit;
import io.github.mjh5153.comply.review.application.read.DecisionEntry;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.application.read.ProposalDetail;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Workbench reads as JDBC projections, each in one read-only transaction with a fixed number of statements:
 * draft page 2 (1 when empty), draft 2 plus history 1, proposal page 2, proposal detail 3 (1 when absent)
 * (RGW-API-01..04, RGW-API-06).
 */
@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-06"})
public final class JdbcReviewReadRepository implements ReviewReadRepository {
    static final String SUMMARY_SELECT = """
            select d.draft_id, d.state, d.version, d.created_at, r.source_id, r.request_key, r.parser_id,
                   r.unit_count, r.source_published, r.edition_note
            from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
            """;
    static final String COUNTS_SQL = """
            select draft_id, status, count(*) as n from comply.rule_proposal
            where draft_id in (:ids) group by draft_id, status""";
    static final String DETAIL_SQL = """
            select p.proposal_id, p.draft_id, p.unit_locator, p.status, p.body::text as body,
                   p.findings::text as findings, p.staged_at, i.model_id, i.prompt_version
            from comply.rule_proposal p
            join comply.catalog_draft d on d.draft_id = p.draft_id
            left join lateral (select model_id, prompt_version from comply.inference_run
                               where inference_id = any(p.inference_ids) and stage = 'RULE_PROPOSAL'
                               order by recorded_at desc, inference_id limit 1) i on true
            where p.draft_id = :d and p.proposal_id = :p""";
    /** The proposal's own unit first, then each supporting locator in order; units are read by primary key. */
    static final String UNITS_SQL = """
            select c.locator, u.kind, u.body::text as body
            from comply.rule_proposal p
            join comply.catalog_draft d on d.draft_id = p.draft_id
            cross join lateral (
                select p.unit_locator as locator, 0::bigint as position
                union all
                select e.value, e.ordinality
                from jsonb_array_elements_text(case when jsonb_typeof(p.body -> 'supportingLocators') = 'array'
                                                    then p.body -> 'supportingLocators' else '[]'::jsonb end)
                     with ordinality as e(value, ordinality)) c
            left join comply.normalized_unit u on u.run_id = d.run_id and u.locator = c.locator
            where p.proposal_id = :p
            order by c.position""";
    static final String DECISION_COLUMNS =
            "select action, outcome, role, subject_ref, reason, findings, decided_at from comply.review_decision ";

    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    public JdbcReviewReadRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readOnly = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        this.readOnly.setReadOnly(true);
    }

    static String draftPageSql(boolean byState, boolean after) {
        return SUMMARY_SELECT + "where true"
                + (byState ? " and d.state = :state" : "")
                + (after ? " and (d.created_at, d.draft_id) < (:createdAt, :draftId)" : "")
                + " order by d.created_at desc, d.draft_id desc limit :fetch";
    }

    static String proposalPageSql(boolean byStatus, boolean after) {
        return """
                select proposal_id, unit_locator, status,
                       body -> 'confidence' ->> 'predicate' as confidence_predicate,
                       body -> 'confidence' ->> 'citation' as confidence_citation,
                       jsonb_array_length(findings) as finding_count, staged_at
                from comply.rule_proposal
                where draft_id = :d"""
                + (byStatus ? " and status = :status" : "")
                + (after ? " and (unit_locator, proposal_id) > (:locator, :proposalId)" : "")
                + " order by unit_locator, proposal_id limit :fetch";
    }

    @Override
    public List<DraftSummary> drafts(DraftState state, DraftKey after, int fetch) {
        return guarded(() -> readOnly.execute(tx -> {
            JdbcClient.StatementSpec spec = jdbc.sql(draftPageSql(state != null, after != null)).param("fetch", fetch);
            if (state != null) {
                spec = spec.param("state", state.name());
            }
            if (after != null) {
                spec = spec.param("createdAt", utc(after.createdAt())).param("draftId", after.draftId());
            }
            return withCounts(spec.query(JdbcReviewReadRepository::summary).list());
        }));
    }

    @Override
    public Optional<DraftSummary> draft(UUID draftId) {
        return guarded(() -> readOnly.execute(tx -> withCounts(jdbc.sql(SUMMARY_SELECT + "where d.draft_id = :d")
                .param("d", draftId).query(JdbcReviewReadRepository::summary).list()).stream().findFirst()));
    }

    @Override
    public List<DecisionEntry> draftHistory(UUID draftId) {
        return guarded(() -> readOnly.execute(tx -> jdbc.sql(DECISION_COLUMNS
                        + "where draft_id = :d and artifact_type = 'DRAFT' order by decided_at, decision_id")
                .param("d", draftId).query(JdbcReviewReadRepository::decision).list()));
    }

    @Override
    public List<ProposalSummary> proposals(UUID draftId, ProposalStatus status, ProposalKey after, int fetch) {
        return guarded(() -> readOnly.execute(tx -> {
            Long drafts = jdbc.sql("select count(*) from comply.catalog_draft where draft_id = :d")
                    .param("d", draftId).query(Long.class).single();
            if (drafts == 0) {
                throw new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND);
            }
            JdbcClient.StatementSpec spec = jdbc.sql(proposalPageSql(status != null, after != null))
                    .param("d", draftId).param("fetch", fetch);
            if (status != null) {
                spec = spec.param("status", status.name());
            }
            if (after != null) {
                spec = spec.param("locator", after.unitLocator()).param("proposalId", after.proposalId());
            }
            return spec.query((rs, n) -> new ProposalSummary(rs.getObject("proposal_id", UUID.class),
                    rs.getString("unit_locator"), ProposalStatus.valueOf(rs.getString("status")),
                    rs.getString("confidence_predicate"), rs.getString("confidence_citation"),
                    rs.getInt("finding_count"), instant(rs, "staged_at"))).list();
        }));
    }

    @Override
    public Optional<ProposalDetail> proposal(UUID draftId, UUID proposalId) {
        return guarded(() -> readOnly.execute(tx -> {
            Optional<ProposalDetail> found = jdbc.sql(DETAIL_SQL).param("d", draftId).param("p", proposalId)
                    .query((rs, n) -> new ProposalDetail(rs.getObject("proposal_id", UUID.class),
                            rs.getObject("draft_id", UUID.class), rs.getString("unit_locator"),
                            ProposalStatus.valueOf(rs.getString("status")), rs.getString("body"),
                            rs.getString("findings"), List.of(), List.of(), rs.getString("model_id"),
                            rs.getString("prompt_version"), instant(rs, "staged_at")))
                    .optional();
            if (found.isEmpty()) {
                return found;
            }
            ProposalDetail d = found.get();
            List<CitedUnit> units = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            jdbc.sql(UNITS_SQL).param("p", proposalId).query((RowCallbackHandler) rs -> {
                String locator = rs.getString("locator");
                if (seen.add(locator)) {
                    units.add(new CitedUnit(locator, rs.getString("kind"), rs.getString("body")));
                }
            });
            List<DecisionEntry> history = jdbc.sql(DECISION_COLUMNS
                            + "where draft_id = :d and proposal_id = :p order by decided_at, decision_id")
                    .param("d", draftId).param("p", proposalId).query(JdbcReviewReadRepository::decision).list();
            return Optional.of(new ProposalDetail(d.proposalId(), d.draftId(), d.unitLocator(), d.status(),
                    d.bodyJson(), d.findingsJson(), units, history, d.modelId(), d.promptVersion(), d.stagedAt()));
        }));
    }

    /** One grouped count query for the whole page; none for an empty page. */
    private List<DraftSummary> withCounts(List<DraftSummary> page) {
        if (page.isEmpty()) {
            return page;
        }
        Map<UUID, Map<ProposalStatus, Long>> counts = new HashMap<>();
        jdbc.sql(COUNTS_SQL).param("ids", page.stream().map(DraftSummary::draftId).toList())
                .query((RowCallbackHandler) rs -> counts
                        .computeIfAbsent(rs.getObject("draft_id", UUID.class), k -> new EnumMap<>(ProposalStatus.class))
                        .put(ProposalStatus.valueOf(rs.getString("status")), rs.getLong("n")));
        return page.stream().map(s -> s.withCounts(counts.getOrDefault(s.draftId(), Map.of()))).toList();
    }

    private static DraftSummary summary(ResultSet rs, int row) throws SQLException {
        return new DraftSummary(rs.getObject("draft_id", UUID.class), DraftState.valueOf(rs.getString("state")),
                rs.getLong("version"), instant(rs, "created_at"), rs.getString("source_id"),
                rs.getString("request_key"), rs.getString("parser_id"), rs.getInt("unit_count"),
                instant(rs, "source_published"), rs.getString("edition_note"), Map.of());
    }

    private static DecisionEntry decision(ResultSet rs, int row) throws SQLException {
        Array findings = rs.getArray("findings");
        return new DecisionEntry(rs.getString("action"), rs.getString("outcome"), rs.getString("role"),
                rs.getString("subject_ref"), rs.getString("reason"),
                findings == null ? List.of() : List.of((String[]) findings.getArray()), instant(rs, "decided_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** A connection or transaction failure is UNAVAILABLE; a ReviewException passes through unchanged. */
    private static <T> T guarded(Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.UNAVAILABLE);
        }
    }
}
