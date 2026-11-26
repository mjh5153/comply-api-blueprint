package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import io.github.mjh5153.comply.review.application.port.PublicationTx;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import javax.sql.DataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Runs a publication in one SERIALIZABLE transaction on the publisher pool; any exception rolls all of it back (NORM-15). */
@Implements({"NORM-15", "AC-06", "INV-03", "AGT-29"})
public final class JdbcPublicationRepository implements PublicationRepository {
    private final PublisherPool pool;
    private final UnaryOperator<PublicationTx> decorator;

    public JdbcPublicationRepository(PublisherPool pool) {
        this(pool, UnaryOperator.identity());
    }

    /** The decorator lets the atomicity IT inject a failure at any step. */
    JdbcPublicationRepository(PublisherPool pool, UnaryOperator<PublicationTx> decorator) {
        this.pool = pool;
        this.decorator = decorator;
    }

    @Override
    public <T> T inTransaction(Function<PublicationTx, T> work) {
        DataSource dataSource = pool.dataSource().orElseThrow(() -> new ReviewException(ReviewErrorCode.UNAVAILABLE));
        TransactionTemplate transaction = new TransactionTemplate(pool.transactionManager());
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
        try {
            return transaction.execute(status -> work.apply(decorator.apply(new JdbcPublicationTx(dataSource))));
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.PUBLICATION_CONFLICT);
        }
    }
}
