package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.application.port.AuditLog;
import io.github.mjh5153.comply.shared.application.port.OutboxWriter;
import io.github.mjh5153.comply.tenancy.application.port.TenantDirectory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

/** Imported by each runtime's composition root; binds core ports to their JDBC implementations (ARCH-02). */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-02"})
public class JdbcAdapters {

    @Bean
    TenantScopedJdbc tenantScopedJdbc(JdbcClient jdbcClient, PlatformTransactionManager transactionManager) {
        return new TenantScopedJdbc(jdbcClient, transactionManager);
    }

    @Bean
    OutboxWriter outboxWriter(JdbcClient jdbcClient) {
        return new JdbcOutboxWriter(jdbcClient);
    }

    @Bean
    AuditLog auditLog(JdbcClient jdbcClient) {
        return new JdbcAuditLog(jdbcClient);
    }

    @Bean
    TenantDirectory tenantDirectory(TenantScopedJdbc scoped, JdbcClient jdbcClient) {
        return new JdbcTenantDirectory(scoped, jdbcClient);
    }
}
