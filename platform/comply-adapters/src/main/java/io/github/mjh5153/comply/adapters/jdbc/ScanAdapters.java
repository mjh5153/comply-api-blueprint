package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Scan path adapters. The static factories build an adapter on any pool: the API application imports this class for
 * its own pool, and the scan worker calls the factories with the worker pool's DataSource (decision 10). Each
 * factory's transaction manager is private to it; transaction resources are keyed by DataSource, so adapters built on
 * one DataSource share one tenant transaction.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02", "DOM-02", "SCAN-15"})
public class ScanAdapters {
    public static JdbcContextRepository contextRepository(DataSource dataSource) {
        return new JdbcContextRepository(scoped(dataSource), dataSource);
    }

    public static JdbcScopeRepository scopeRepository(DataSource dataSource) {
        return new JdbcScopeRepository(scoped(dataSource), dataSource);
    }

    public static JdbcPublishedRulesetReader publishedRulesetReader(DataSource dataSource) {
        return new JdbcPublishedRulesetReader(dataSource);
    }

    public static JdbcScanRepository scanRepository(DataSource dataSource) {
        return new JdbcScanRepository(scoped(dataSource), dataSource);
    }

    public static JdbcScanResultRepository scanResultRepository(DataSource dataSource) {
        return new JdbcScanResultRepository(scoped(dataSource), dataSource);
    }

    public static JdbcOutboxRelayRepository outboxRelayRepository(DataSource dataSource) {
        return new JdbcOutboxRelayRepository(scoped(dataSource), dataSource);
    }

    private static TenantScopedJdbc scoped(DataSource dataSource) {
        return new TenantScopedJdbc(dataSource, new DataSourceTransactionManager(dataSource));
    }

    @Bean
    JdbcContextRepository jdbcContextRepository(DataSource dataSource) {
        return contextRepository(dataSource);
    }

    @Bean
    JdbcScopeRepository jdbcScopeRepository(DataSource dataSource) {
        return scopeRepository(dataSource);
    }

    @Bean
    JdbcPublishedRulesetReader jdbcPublishedRulesetReader(DataSource dataSource) {
        return publishedRulesetReader(dataSource);
    }

    @Bean
    JdbcScanRepository jdbcScanRepository(DataSource dataSource) {
        return scanRepository(dataSource);
    }

    @Bean
    JdbcScanResultRepository jdbcScanResultRepository(DataSource dataSource) {
        return scanResultRepository(dataSource);
    }

    @Bean
    JdbcOutboxRelayRepository jdbcOutboxRelayRepository(DataSource dataSource) {
        return outboxRelayRepository(dataSource);
    }
}
