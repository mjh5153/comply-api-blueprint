package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.shared.application.port.TraceparentSource;
import java.time.Clock;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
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
@Implements({"ARCH-02", "DOM-02", "SCAN-15", "GCP-12"})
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

    /** The repository stamps each outbox row with the current traceparent, if any (GCP-12). */
    public static JdbcScanRepository scanRepository(DataSource dataSource, TraceparentSource traceparents) {
        return new JdbcScanRepository(scoped(dataSource), dataSource, traceparents);
    }

    public static JdbcScanResultRepository scanResultRepository(DataSource dataSource) {
        return new JdbcScanResultRepository(scoped(dataSource), dataSource);
    }

    /** The explanation rows and usage of the current tenant, on the API pool. */
    public static JdbcExplanationStore explanationStore(DataSource dataSource, ExplanationCodec codec) {
        return new JdbcExplanationStore(scoped(dataSource), dataSource, codec);
    }

    /** The relay pool is empty when the relay role is not configured; the drain then fails closed. */
    public static JdbcOutboxRelayRepository outboxRelayRepository(DataSource dataSource,
            Optional<DataSource> relayPool) {
        return new JdbcOutboxRelayRepository(scoped(dataSource), dataSource, relayPool);
    }

    public static JdbcOutboxRelayRepository outboxRelayRepository(DataSource dataSource) {
        return outboxRelayRepository(dataSource, Optional.empty());
    }

    public static JdbcScanAudit scanAudit(DataSource dataSource) {
        return new JdbcScanAudit(scoped(dataSource), dataSource);
    }

    /**
     * The shared evidence bundle store on the given pool, which must be the worker pool: only worker_rw may write the
     * table. It is registered as a derived copy only when the context has a registry (none exists in the API, which
     * never builds a bundle).
     */
    public static JdbcEvidenceBundleStore evidenceBundleStore(DataSource workerPool, Clock clock,
            Optional<DerivedCopyRegistry> registry) {
        JdbcEvidenceBundleStore store = new JdbcEvidenceBundleStore(workerPool, publishedRulesetReader(workerPool),
                clock);
        registry.ifPresent(r -> r.register(store));
        return store;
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
    JdbcScanRepository jdbcScanRepository(DataSource dataSource, ObjectProvider<TraceparentSource> traceparents) {
        return scanRepository(dataSource, traceparents.getIfAvailable(TraceparentSource::none));
    }

    @Bean
    JdbcScanResultRepository jdbcScanResultRepository(DataSource dataSource) {
        return scanResultRepository(dataSource);
    }

    @Bean
    JdbcOutboxRelayRepository jdbcOutboxRelayRepository(DataSource dataSource, RelayPool relayPool) {
        return outboxRelayRepository(dataSource, relayPool.dataSource());
    }

    @Bean
    JdbcScanAudit jdbcScanAudit(DataSource dataSource) {
        return scanAudit(dataSource);
    }

    /** Closed with the context. Not a DataSource bean: see {@link RelayPool}. */
    @Bean(destroyMethod = "close")
    RelayPool relayPool(@Value("${comply.relay-db.url:}") String url,
            @Value("${comply.relay-db.username:}") String username,
            @Value("${comply.relay-db.password:}") String password,
            @Value("${comply.relay-pool-size:1}") int poolSize) {
        return RelayPool.configured(url, username, password, poolSize);
    }
}
