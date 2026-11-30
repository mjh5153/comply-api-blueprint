package io.github.mjh5153.comply.adapters.jdbc;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import io.github.mjh5153.comply.Implements;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;

/** One Hikari pool's in-use connections against its maximum (OBS-22). */
@Implements({"OBS-22"})
public record PoolUsage(String pool, int active, int max) {
    public PoolUsage {
        Objects.requireNonNull(pool, "pool");
    }

    /** A whole percentage, rounded down: a log-based metric cannot divide. */
    public int usagePct() {
        return max <= 0 ? 0 : active * 100 / max;
    }

    public static Optional<PoolUsage> of(String pool, DataSource dataSource) {
        if (!(dataSource instanceof HikariDataSource)) {
            return Optional.empty();
        }
        HikariDataSource hikari = (HikariDataSource) dataSource;
        HikariPoolMXBean bean = hikari.getHikariPoolMXBean();
        if (hikari.isClosed() || bean == null) {
            return Optional.empty();
        }
        return Optional.of(new PoolUsage(pool, bean.getActiveConnections(), hikari.getMaximumPoolSize()));
    }
}
