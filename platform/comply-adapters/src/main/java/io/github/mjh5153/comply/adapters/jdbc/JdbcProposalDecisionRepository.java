package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ProposalDecisionRepository;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalRecord;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Proposal decisions on the API pool. The V8 triggers enforce the proposal state machine and require, at commit, a
 * matching review decision in the same transaction as any move to ACCEPTED or REJECTED (ARCH-18, decision 21).
 */
@Implements({"DATA-17", "ARCH-18", "FR-06"})
public final class JdbcProposalDecisionRepository implements ProposalDecisionRepository {
    /** The GET read model: the proposal document and its verifier findings, as stored. */
    public record ProposalView(UUID proposalId, String unitLocator, ProposalStatus status, String bodyJson,
            String findingsJson) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final TransactionTemplate readOnly;

    public JdbcProposalDecisionRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        JdbcTransactionManager manager = new JdbcTransactionManager(dataSource);
        this.transactions = new TransactionTemplate(manager);
        this.readOnly = new TransactionTemplate(manager);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public Optional<ProposalRecord> find(UUID draftId, UUID proposalId) {
        return guarded(() -> readOnly.execute(status -> jdbc.sql("""
                        select p.proposal_id, p.draft_id, d.state, p.status, p.version
                        from comply.rule_proposal p join comply.catalog_draft d on d.draft_id = p.draft_id
                        where p.proposal_id = :p and p.draft_id = :d""")
                .param("p", proposalId).param("d", draftId)
                .query((rs, n) -> new ProposalRecord(rs.getObject("proposal_id", UUID.class),
                        rs.getObject("draft_id", UUID.class), DraftState.valueOf(rs.getString("state")),
                        ProposalStatus.valueOf(rs.getString("status")), rs.getLong("version")))
                .optional()));
    }

    /**
     * The guarded update and the decision insert share one transaction. The decision is inserted only when exactly one
     * row moved, so a lost race stores nothing.
     */
    @Override
    public boolean decide(ReviewDecision decision, long expectedVersion, ProposalStatus from, ProposalStatus to) {
        return guarded(() -> Boolean.TRUE.equals(transactions.execute(status -> {
            int moved = jdbc.sql("""
                            update comply.rule_proposal set status = :to, version = version + 1
                            where proposal_id = :p and draft_id = :d and version = :v and status = :from
                              and exists (select 1 from comply.catalog_draft
                                          where draft_id = :d and state = 'DRAFT_AI_PROPOSED')""")
                    .param("to", to.name()).param("p", decision.proposalId()).param("d", decision.draftId())
                    .param("v", expectedVersion).param("from", from.name()).update();
            if (moved != 1) {
                return false;
            }
            ReviewDataAccess.insertDecision(jdbc, decision);
            return true;
        })));
    }

    /** All proposals of a draft. DRAFT_NOT_FOUND when the draft does not exist. */
    public List<ProposalView> list(UUID draftId) {
        return guarded(() -> readOnly.execute(status -> {
            boolean exists = jdbc.sql("select count(*) from comply.catalog_draft where draft_id = :d")
                    .param("d", draftId).query(Integer.class).single() == 1;
            if (!exists) {
                throw new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND);
            }
            return jdbc.sql("""
                            select proposal_id, unit_locator, status, body::text as body, findings::text as findings
                            from comply.rule_proposal where draft_id = :d order by unit_locator, proposal_id""")
                    .param("d", draftId)
                    .query((rs, n) -> new ProposalView(rs.getObject("proposal_id", UUID.class),
                            rs.getString("unit_locator"), ProposalStatus.valueOf(rs.getString("status")),
                            rs.getString("body"), rs.getString("findings")))
                    .list();
        }));
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }
}
