package io.github.mjh5153.comply.adapters.jdbc;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.mjh5153.comply.Implements;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.support.JdbcTransactionManager;

/**
 * The publisher role's own small pool, with its own credentials (AGT-29). Not a DataSource bean: a second DataSource
 * bean would switch off Boot's DataSource auto-configuration (decision 10). Unconfigured means publish is UNAVAILABLE.
 */
@Implements({"AGT-29"})
public final class PublisherPool implements AutoCloseable {
    private final HikariDataSource dataSource;
    private final JdbcTransactionManager transactionManager;

    private PublisherPool(HikariDataSource dataSource) {
        this.dataSource = dataSource;
        this.transactionManager = dataSource == null ? null : new JdbcTransactionManager(dataSource);
    }

    public static PublisherPool configured(String url, String user, String password, int maximumPoolSize) {
        if (url == null || url.isBlank()) {
            return new PublisherPool(null);
        }
        HikariConfig config = new HikariConfig();
        config.setPoolName("comply-publisher");
        config.setJdbcUrl(url);
        config.setUsername(user);
        config.setPassword(password);
        config.setMaximumPoolSize(maximumPoolSize);
        config.setMinimumIdle(0);
        config.setConnectionTimeout(3000);
        config.setValidationTimeout(1000);
        // Start even when the database is down; each publish then fails with UNAVAILABLE.
        config.setInitializationFailTimeout(-1);
        return new PublisherPool(new HikariDataSource(config));
    }

    Optional<DataSource> dataSource() {
        return Optional.ofNullable(dataSource);
    }

    JdbcTransactionManager transactionManager() {
        return transactionManager;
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
}
