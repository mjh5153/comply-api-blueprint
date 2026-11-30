package io.github.mjh5153.comply.adapters.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.Implements;
import java.util.Optional;
import javax.sql.DataSource;

/**
 * The outbox relay role's own small pool, with its own credentials (DEC-RELAY-ROLE). It is not a DataSource bean: a
 * second DataSource bean would switch off Boot's DataSource auto-configuration, and Flyway and JPA must never see it.
 * Unconfigured (a blank URL) means the drain endpoint answers RELAY_NOT_CONFIGURED.
 */
@Implements({"DEC-RELAY-ROLE"})
public final class RelayPool implements AutoCloseable {
    private final HikariDataSource dataSource;

    private RelayPool(HikariDataSource dataSource) {
        this.dataSource = dataSource;
    }

    public static RelayPool configured(String url, String user, String password, int maximumPoolSize) {
        if (url == null || url.isBlank()) {
            return new RelayPool(null);
        }
        HikariConfig config = new HikariConfig();
        config.setPoolName("comply-relay");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(maximumPoolSize);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(3000);
        config.setValidationTimeout(1000);
        // Start even when the database is down; each drain then fails and the next one retries.
        config.setInitializationFailTimeout(-1);
        return new RelayPool(new HikariDataSource(config));
    }

    /** Empty when the relay is not configured. */
    public Optional<DataSource> dataSource() {
        return Optional.ofNullable(dataSource);
    }

    /** In-use connections, without exposing the pool itself (OBS-22). Empty when the pool is not configured. */
    public Optional<PoolUsage> usage(String name) {
        return dataSource == null ? Optional.empty() : PoolUsage.of(name, dataSource);
    }

    @Override
    public void close() {
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Override
    public String toString() {
        return "RelayPool[configured=" + (dataSource != null) + "]";
    }
}
