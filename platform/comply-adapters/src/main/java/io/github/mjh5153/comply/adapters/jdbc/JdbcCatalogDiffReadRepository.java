package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.CatalogDiffReadRepository;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Diff reads for the operator endpoints, each in one read-only transaction on the API pool (RKG-22). */
@Implements({"RKG-22"})
public final class JdbcCatalogDiffReadRepository implements CatalogDiffReadRepository {
    private final JdbcClient jdbc;
    private final TransactionTemplate readOnly;

    public JdbcCatalogDiffReadRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.readOnly = new TransactionTemplate(new JdbcTransactionManager(dataSource));
        this.readOnly.setReadOnly(true);
    }

    @Override
    public Optional<CatalogVersionId> currentCatalog() {
        return guarded(() -> readOnly.execute(tx -> jdbc.sql("select catalog_version_id from comply.current_published")
                .query((rs, n) -> rs.getString(1)).optional().map(CatalogVersionId::of)));
    }

    @Override
    public DiffSide side(List<UUID> runIds) {
        return guarded(() -> readOnly.execute(tx -> DiffData.side(jdbc, runIds)));
    }

    @Override
    public List<DiffRule> rules(RulesetVersionId ruleset) {
        return guarded(() -> readOnly.execute(tx -> DiffData.rules(jdbc, ruleset)));
    }

    @Override
    public Optional<StoredDiff> stored(CatalogVersionId id) {
        return guarded(() -> readOnly.execute(tx -> DiffData.stored(jdbc, id)));
    }

    @Override
    public Optional<CatalogVersionId> publishedVersionOf(UUID draftId) {
        return guarded(() -> readOnly.execute(tx -> jdbc.sql(
                        "select catalog_version_id from comply.catalog_version where draft_id = :d")
                .param("d", draftId).query((rs, n) -> rs.getString(1)).optional().map(CatalogVersionId::of)));
    }

    private static <T> T guarded(Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.UNAVAILABLE);
        }
    }
}
