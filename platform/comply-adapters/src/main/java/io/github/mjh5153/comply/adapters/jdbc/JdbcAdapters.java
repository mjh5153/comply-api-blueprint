package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.application.port.AuditLog;
import io.github.mjh5153.comply.shared.application.port.OutboxWriter;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/**
 * Imported by each runtime's composition root; binds core ports to their JDBC implementations (ARCH-02).
 * Everything is built from the one injected DataSource. The JdbcClient and the transaction manager are kept private
 * (not beans) so they cannot clash with a transaction manager Boot auto-configures; transaction resources are keyed
 * by DataSource, so this private manager and any other manager on the same DataSource share one transaction.
 * The private manager does not receive Boot's TransactionManagerCustomizers.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02"})
public class JdbcAdapters {
    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final DataSourceTransactionManager transactionManager;

    JdbcAdapters(DataSource dataSource) {
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
        this.transactionManager = new DataSourceTransactionManager(dataSource);
    }

    @Bean
    TenantScopedJdbc tenantScopedJdbc() {
        return new TenantScopedJdbc(dataSource, jdbc, transactionManager);
    }

    @Bean
    OutboxWriter outboxWriter() {
        return new JdbcOutboxWriter(dataSource, jdbc);
    }

    @Bean
    AuditLog auditLog() {
        return new JdbcAuditLog(dataSource, jdbc);
    }

    @Bean
    TenantDirectory tenantDirectory(TenantScopedJdbc scoped) {
        return new JdbcTenantDirectory(scoped, dataSource, jdbc);
    }
}
