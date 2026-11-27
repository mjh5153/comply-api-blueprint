package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.EvidenceReader;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The draft and its own run's units in document order, plus each locator's body in the current published run of the
 * same source and request (for change impact). Reads only; one read-only transaction gives one consistent view.
 */
@Implements({"AGT-03", "AGT-26", "NORM-11"})
public final class JdbcEvidenceReader implements EvidenceReader {
    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    public JdbcEvidenceReader(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readOnly = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        this.readOnly.setReadOnly(true);
    }

    @Override
    public Optional<DraftContext> load(UUID draftId) {
        return guarded(() -> readOnly.execute(status -> jdbc.sql("""
                        select d.state, d.version, r.run_id, r.parser_id
                        from comply.catalog_draft d join comply.normalization_run r on r.run_id = d.run_id
                        where d.draft_id = :id""")
                .param("id", draftId)
                .query((rs, n) -> new DraftRow(DraftState.valueOf(rs.getString("state")), rs.getLong("version"),
                        rs.getObject("run_id", UUID.class), rs.getString("parser_id")))
                .optional()
                .map(row -> new DraftContext(draftId, row.runId(), row.parserId(), row.state(), row.version(),
                        units(row.runId()), publishedBodies(row.runId())))));
    }

    private List<EvidenceUnit> units(UUID runId) {
        return jdbc.sql("""
                        select locator, parent_locator, kind, body::text as body from comply.normalized_unit
                        where run_id = :run order by ordinal, locator""")
                .param("run", runId)
                .query((rs, n) -> new EvidenceUnit(rs.getString("locator"), rs.getString("parent_locator"),
                        rs.getString("kind"), rs.getString("body")))
                .list();
    }

    private Map<String, String> publishedBodies(UUID runId) {
        Map<String, String> bodies = new LinkedHashMap<>();
        jdbc.sql("""
                        select u.locator, u.body::text as body
                        from comply.current_published p
                        join comply.catalog_version_member m on m.catalog_version_id = p.catalog_version_id
                        join comply.normalization_run pub on pub.run_id = m.run_id
                        join comply.normalization_run own on own.source_id = pub.source_id
                            and own.request_key = pub.request_key
                        join comply.normalized_unit u on u.run_id = pub.run_id
                        where own.run_id = :run order by u.locator""")
                .param("run", runId)
                .query((RowCallbackHandler) rs -> bodies.put(rs.getString("locator"), rs.getString("body")));
        return bodies;
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }

    private record DraftRow(DraftState state, long version, UUID runId, String parserId) {
    }
}
