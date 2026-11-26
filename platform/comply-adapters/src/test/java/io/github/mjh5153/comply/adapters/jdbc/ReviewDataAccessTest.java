package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.sql.SQLException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionSystemException;

@Implements({"FR-07", "DATA-18"})
class ReviewDataAccessTest {
    private static TransactionSystemException commitFailure(String sqlState) {
        return new TransactionSystemException("Could not commit JDBC transaction",
                new SQLException("commit failed", sqlState));
    }

    @Test
    @Tag("FR-07")
    @Tag("DATA-18")
    void FR07_DATA18_aSerializationFailureAtCommitMapsToTheGivenConflict() {
        RuntimeException translated = ReviewDataAccess.translate(commitFailure("40001"), ReviewErrorCode.CONCURRENT_UPDATE);

        assertThat(translated).isInstanceOf(ReviewException.class);
        assertThat(((ReviewException) translated).code()).isEqualTo(ReviewErrorCode.CONCURRENT_UPDATE);
        assertThat(((ReviewException) ReviewDataAccess.translate(commitFailure("40001"),
                ReviewErrorCode.PUBLICATION_CONFLICT)).code()).isEqualTo(ReviewErrorCode.PUBLICATION_CONFLICT);
    }

    @Test
    @Tag("FR-07")
    @Tag("DATA-18")
    void FR07_DATA18_aConnectionFailureAtCommitMapsToUnavailable() {
        RuntimeException translated = ReviewDataAccess.translate(commitFailure("08006"), ReviewErrorCode.CONCURRENT_UPDATE);

        assertThat(translated).isInstanceOf(ReviewException.class);
        assertThat(((ReviewException) translated).code()).isEqualTo(ReviewErrorCode.UNAVAILABLE);
    }
}
