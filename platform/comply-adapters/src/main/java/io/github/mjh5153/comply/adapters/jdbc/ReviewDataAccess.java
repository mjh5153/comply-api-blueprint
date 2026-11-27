package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.CurrentPointer;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** SQL and error translation shared by the reviewer repository (API pool) and the publication transaction (publisher pool). */
@Implements({"FR-07", "DATA-18", "AC-06"})
final class ReviewDataAccess {
    private ReviewDataAccess() {
    }

    static MemberRun memberRun(ResultSet rs) throws SQLException {
        return new MemberRun(rs.getObject("run_id", UUID.class), SourceId.of(rs.getString("source_id")),
                rs.getString("request_key"), ContentHash.parse(rs.getString("content_hash")),
                new RecordedInstant(rs.getTimestamp("processed_at").toInstant()));
    }

    static CurrentPointer currentPointer(JdbcClient jdbc, boolean lock) {
        return jdbc.sql("select catalog_version_id, version from comply.current_published" + (lock ? " for update" : ""))
                .query((rs, n) -> new CurrentPointer(
                        rs.getString(1) == null ? null : CatalogVersionId.of(rs.getString(1)), rs.getLong(2)))
                .single();
    }

    static List<MemberRun> membersOf(JdbcClient jdbc, CatalogVersionId id) {
        return jdbc.sql("""
                        select r.run_id, r.source_id, r.request_key, r.content_hash, r.processed_at
                        from comply.catalog_version_member m join comply.normalization_run r on r.run_id = m.run_id
                        where m.catalog_version_id = :id order by r.source_id, r.request_key""")
                .param("id", id.value()).query((rs, n) -> memberRun(rs)).list();
    }

    static boolean casDraft(JdbcClient jdbc, UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        return jdbc.sql("""
                        update comply.catalog_draft set state = :to, version = version + 1
                        where draft_id = :id and version = :expected and state = :from""")
                .param("to", to.name()).param("id", draftId).param("expected", expectedVersion).param("from", from.name())
                .update() == 1;
    }

    static void insertDecision(JdbcClient jdbc, ReviewDecision d) {
        jdbc.sql("""
                        insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                            decided_at, reason, findings, artifact_type, proposal_id)
                        values (:id, :draft, :action, :outcome, :subject, :role, :at, :reason, :findings, :artifact,
                            :proposal)""")
                .param("id", d.decisionId()).param("draft", d.draftId()).param("action", d.action().name())
                .param("outcome", d.outcome().name()).param("subject", d.subjectRef()).param("role", d.role().name())
                .param("at", d.decidedAt().value().atOffset(ZoneOffset.UTC))
                .param("reason", d.reason() == null ? null : d.reason().name())
                .param("findings", d.findings().stream().map(Enum::name).toArray(String[]::new))
                .param("artifact", d.proposalId() == null ? "DRAFT" : "RULE_PROPOSAL")
                .param("proposal", d.proposalId())
                .update();
    }

    /**
     * A database that cannot be reached is UNAVAILABLE (503); a serialization failure, deadlock or unique violation is
     * the given conflict (409), also when it surfaces at commit inside a TransactionSystemException.
     * Anything else, a ReviewException included, passes through unchanged.
     */
    static RuntimeException translate(RuntimeException e, ReviewErrorCode conflict) {
        if (e instanceof CannotGetJdbcConnectionException || e instanceof CannotCreateTransactionException) {
            return new ReviewException(ReviewErrorCode.UNAVAILABLE, e);
        }
        // A commit-time failure that the transaction manager did not translate arrives as a TransactionSystemException.
        if (!(e instanceof DataAccessException) && !(e instanceof TransactionSystemException)) {
            return e;
        }
        String state = sqlState(e);
        if (state != null && state.startsWith("08")) {
            return new ReviewException(ReviewErrorCode.UNAVAILABLE, e);
        }
        if ("40001".equals(state) || "40P01".equals(state) || "23505".equals(state)) {
            return new ReviewException(conflict, e);
        }
        return e;
    }

    private static String sqlState(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s && s.getSQLState() != null) {
                return s.getSQLState();
            }
        }
        return null;
    }
}
