package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Session-level {@code pg_try_advisory_lock} on a connection dedicated to the source's work. If the process dies, the
 * connection closes and PostgreSQL releases the lock, so a crashed run never blocks the next one (ING-05, ARCH-12).
 */
@Implements({"ING-05", "ARCH-12"})
public final class JdbcSourceLock implements SourceLock {
    private final DataSource dataSource;

    public JdbcSourceLock(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public Optional<Held> tryLock(LockKey key) {
        Connection connection = null;
        try {
            connection = dataSource.getConnection();
            connection.setAutoCommit(true);
            if (!call(connection, "select pg_try_advisory_lock(?)", key)) {
                connection.close();
                return Optional.empty();
            }
            Connection held = connection;
            return Optional.of(() -> release(held, key));
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new DataAccessResourceFailureException("cannot take the source lock", e);
        }
    }

    private static void release(Connection connection, LockKey key) {
        try {
            call(connection, "select pg_advisory_unlock(?)", key);
        } catch (SQLException e) {
            throw new DataAccessResourceFailureException("cannot release the source lock", e);
        } finally {
            closeQuietly(connection);
        }
    }

    private static boolean call(Connection connection, String sql, LockKey key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, key.value());
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // the lock dies with the session; nothing else to do
        }
    }
}
