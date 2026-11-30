package io.github.mjh5153.comply.adapters.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.Implements;
import java.util.Optional;
import javax.sql.DataSource;

/**
 * The data_disposer role's own small pool, with its own credentials (DEC-DISPOSER-ROLE). Like {@link RelayPool} it is not
 * a DataSource bean: a second DataSource bean would switch off Boot's DataSource auto-configuration, and Flyway and JPA
 * must never see it. Unconfigured (a blank URL) means the disposition endpoint answers DISPOSER_NOT_CONFIGURED.
 */
@Implements({"DEC-DISPOSER-ROLE"})
public final class DisposerPool implements AutoCloseable {
    private final HikariDataSource dataSource;

    private DisposerPool(HikariDataSource dataSource) {
        this.dataSource = dataSource;
    }

    public static DisposerPool configured(String url, String user, String password, int maximumPoolSize) {
        if (url == null || url.isBlank()) {
            return new DisposerPool(null);
        }
        HikariConfig config = new HikariConfig();
        config.setPoolName("comply-disposer");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(maximumPoolSize);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(3000);
        config.setValidationTimeout(1000);
        // Start even when the database is down; each run then fails and the next one retries.
        config.setInitializationFailTimeout(-1);
        return new DisposerPool(new HikariDataSource(config));
    }

    /** Empty when the disposer is not configured. */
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
        return "DisposerPool[configured=" + (dataSource != null) + "]";
    }
}
