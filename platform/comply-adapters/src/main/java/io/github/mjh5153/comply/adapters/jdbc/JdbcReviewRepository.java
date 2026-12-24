package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.normalization.application.port.UnitSchemaCheck;
import io.github.mjh5153.comply.normalization.domain.NormalizedUnit;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import io.github.mjh5153.comply.normalization.domain.UnitKind;
import io.github.mjh5153.comply.review.application.CurrentPointer;
import io.github.mjh5153.comply.review.application.port.DraftRepository;
import io.github.mjh5153.comply.review.application.port.ReviewDecisionRepository;
import io.github.mjh5153.comply.review.application.port.ReviewMetricsSource;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.ProposalCheck;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.UnitCheck;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.PredicateFinding;
import io.github.mjh5153.comply.rules.domain.PredicateTypeCheck;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reviewer reads and writes on the API pool. Shared-catalog tables carry no tenant column or RLS policy, so no tenant
 * binding applies; grants govern access (V7). Loading a draft re-runs the canonical schema check per unit (NORM-16).
 */
@Implements({"FR-07", "DATA-18", "NORM-16", "OBS-08", "DATA-34", "AC-05"})
public final class JdbcReviewRepository implements DraftRepository, ReviewDecisionRepository, ReviewMetricsSource {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JacksonStageCodec CODEC = new JacksonStageCodec();
    private static final TypeReference<Map<String, Object>> BODY = new TypeReference<>() {
    };

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final TransactionTemplate readOnly;
    private final UnitSchemaCheck schema;

    public JdbcReviewRepository(DataSource dataSource, UnitSchemaCheck schema) {
        this.jdbc = JdbcClient.create(dataSource);
        JdbcTransactionManager manager = new JdbcTransactionManager(dataSource);
        this.transactions = new TransactionTemplate(manager);
        this.readOnly = new TransactionTemplate(manager);
        this.readOnly.setReadOnly(true);
        this.schema = schema;
    }

    @Override
    public Optional<DraftSnapshot> snapshot(UUID draftId) {
        // One read-only transaction: the draft row and its units use a single connection and one consistent view.
        return guarded(() -> readOnly.execute(status -> {
            Optional<DraftRow> row = jdbc.sql("""
                            select d.draft_id, d.state, d.version, d.created_at, r.run_id, r.source_id, r.request_key,
                                r.content_hash, r.processed_at, r.parser_id, r.status, r.unit_count
                            from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
                            where d.draft_id = :id""")
                    .param("id", draftId)
                    .query((rs, n) -> new DraftRow(DraftState.valueOf(rs.getString("state")), rs.getLong("version"),
                            new RecordedInstant(rs.getObject("created_at", OffsetDateTime.class).toInstant()),
                            ReviewDataAccess.memberRun(rs), ParserId.fromWire(rs.getString("parser_id")),
                            rs.getString("status").equals("SUCCEEDED"), rs.getInt("unit_count")))
                    .optional();
            return row.map(r -> {
                List<UnitCheck> units = units(r.run().runId(), r.parser());
                Set<String> locators = units.stream().map(UnitCheck::locator).collect(Collectors.toSet());
                return new DraftSnapshot(draftId, r.state(), r.version(), r.createdAt(), r.run(), r.succeeded(),
                        r.unitCount(), units, proposals(draftId, locators));
            });
        }));
    }

    @Override
    public CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current) {
        return guarded(() -> readOnly.execute(status -> CarryForwardData.inputs(jdbc, draftId, newRun, current)));
    }

    private record DraftRow(DraftState state, long version, RecordedInstant createdAt, MemberRun run,
                            Optional<ParserId> parser, boolean succeeded, int unitCount) {
    }

    private List<UnitCheck> units(UUID runId, Optional<ParserId> parser) {
        return jdbc.sql("""
                        select locator, parent_locator, ordinal, kind, body::text as body
                        from comply.normalized_unit where run_id = :run order by locator""")
                .param("run", runId)
                .query((rs, n) -> new UnitCheck(rs.getString("locator"), rs.getString("parent_locator"),
                        parser.isPresent() && schemaValid(parser.get(), rs)))
                .list();
    }

    /** One precomputed check per proposal; review never reads predicates itself (decision 12). */
    private List<ProposalCheck> proposals(UUID draftId, Set<String> runLocators) {
        Map<String, FactDefinition> facts = JdbcFactCatalog.load(jdbc);
        return jdbc.sql("""
                        select proposal_id, status, unit_locator, body::text as body
                        from comply.rule_proposal where draft_id = :id order by unit_locator, proposal_id""")
                .param("id", draftId)
                .query((rs, n) -> check(rs.getObject("proposal_id", UUID.class),
                        ProposalStatus.valueOf(rs.getString("status")), rs.getString("unit_locator"),
                        rs.getString("body"), facts, runLocators))
                .list();
    }

    static ProposalCheck check(UUID id, ProposalStatus status, String unitLocator, String body,
            Map<String, FactDefinition> facts, Set<String> runLocators) {
        RuleProposal p;
        try {
            p = CODEC.decodeProposal(body);
        } catch (FailClosed e) {
            return new ProposalCheck(id, status, false, true, runLocators.contains(unitLocator));
        }
        boolean predicateValid = true;
        boolean factsDefined = true;
        boolean locatorsPresent = runLocators.contains(unitLocator) && runLocators.containsAll(p.supportingLocators());
        for (PredicateFinding f : PredicateTypeCheck.check(p.predicate(), facts, runLocators)) {
            switch (f.kind()) {
                case FACT_UNDEFINED:
                    factsDefined = false;
                    break;
                case LOCATOR_UNKNOWN:
                    locatorsPresent = false;
                    break;
                default:
                    predicateValid = false;
                    break;
            }
        }
        return new ProposalCheck(id, status, predicateValid, factsDefined, locatorsPresent);
    }

    private boolean schemaValid(ParserId parser, ResultSet rs) throws SQLException {
        try {
            NormalizedUnit unit = new NormalizedUnit(rs.getString("locator"), rs.getString("parent_locator"),
                    rs.getInt("ordinal"), UnitKind.valueOf(rs.getString("kind")), JSON.readValue(rs.getString("body"), BODY));
            return schema.valid(parser, unit);
        } catch (IllegalArgumentException | JsonProcessingException e) {
            return false;
        }
    }

    @Override
    public List<MemberRun> currentMembers() {
        return guarded(() -> {
            CurrentPointer pointer = ReviewDataAccess.currentPointer(jdbc, false);
            return pointer.catalogVersionId() == null ? List.of() : ReviewDataAccess.membersOf(jdbc, pointer.catalogVersionId());
        });
    }

    @Override
    public boolean decide(ReviewDecision decision, long expectedVersion, DraftState from, DraftState to) {
        return guarded(() -> transactions.execute(status -> {
            if (!ReviewDataAccess.casDraft(jdbc, decision.draftId(), expectedVersion, from, to)) {
                return false;
            }
            ReviewDataAccess.insertDecision(jdbc, decision);
            return true;
        }));
    }

    @Override
    public void record(ReviewDecision decision) {
        guarded(() -> {
            ReviewDataAccess.insertDecision(jdbc, decision);
            return null;
        });
    }

    @Override
    public Map<DraftState, Instant> oldestUnpublished() {
        Map<DraftState, Instant> oldest = new EnumMap<>(DraftState.class);
        jdbc.sql("""
                        select state, min(created_at) as oldest from comply.catalog_draft
                        where state in ('DRAFT_PARSED', 'VALIDATED', 'HUMAN_APPROVED') group by state""")
                .query((RowCallbackHandler) rs -> oldest.put(DraftState.valueOf(rs.getString("state")),
                        rs.getObject("oldest", OffsetDateTime.class).toInstant()));
        return oldest;
    }

    @Override
    public Optional<Duration> lastPublicationLag() {
        return jdbc.sql("""
                        select v.published_at, d.created_at from comply.current_published p
                        join comply.catalog_version v on v.catalog_version_id = p.catalog_version_id
                        join comply.catalog_draft d on d.draft_id = v.draft_id""")
                .query((rs, n) -> Duration.between(rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("published_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }
}
