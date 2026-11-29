package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;

@Implements({"TEST-08", "OBS-03"})
class JdbcFailuresTest {
    /** The port the proxy wraps in these tests. */
    public interface Port {
        String read(String key);
    }

    @Test
    @Tag("TEST-08")
    void TEST08_everyDatabaseUnavailableFailureBecomesATransientFailureWithAFixedCode() {
        SQLException cause = new SQLTransientConnectionException("host db.internal refused");
        RuntimeException[] unavailable = {
                new QueryTimeoutException("slow", cause),
                new RecoverableDataAccessException("recoverable", cause),
                new DataAccessResourceFailureException("resource", cause),
                new CannotGetJdbcConnectionException("no connection", cause),
                new CannotCreateTransactionException("no transaction", cause)};

        for (RuntimeException failure : unavailable) {
            RuntimeException translated = JdbcFailures.translate(failure);

            assertThat(translated).isInstanceOfSatisfying(TransientFailure.class,
                    t -> assertThat(t.code()).isEqualTo("DB_UNAVAILABLE"));
            assertThat(translated.getMessage()).isEqualTo("DB_UNAVAILABLE").doesNotContain("db.internal");
            assertThat(translated.getCause()).isNull();
        }
    }

    @Test
    @Tag("TEST-08")
    void TEST08_anyOtherFailureIsReturnedAsIsAndAProxyTranslatesWhatAPortThrows() {
        RuntimeException duplicate = new DuplicateKeyException("duplicate");
        IllegalStateException programmingError = new IllegalStateException("bug");

        assertThat(JdbcFailures.translate(duplicate)).isSameAs(duplicate);
        assertThat(JdbcFailures.translate(programmingError)).isSameAs(programmingError);

        Port flaky = key -> {
            throw new CannotGetJdbcConnectionException("down", new SQLTransientConnectionException("down"));
        };
        Port broken = key -> {
            throw programmingError;
        };
        Port healthy = key -> "value-of-" + key;

        assertThatThrownBy(() -> JdbcFailures.translating(Port.class, flaky).read("a"))
                .isInstanceOf(TransientFailure.class).hasMessage("DB_UNAVAILABLE");
        assertThatThrownBy(() -> JdbcFailures.translating(Port.class, broken).read("a")).isSameAs(programmingError);
        assertThat(JdbcFailures.translating(Port.class, healthy).read("a")).isEqualTo("value-of-a");
    }
}
