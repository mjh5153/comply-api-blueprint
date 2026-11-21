package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Opens (or joins) a transaction and binds app.tenant_id transaction-locally from TenantContext (SEC-04). */
@Implements({"SEC-04", "SEC-03", "FR-12"})
public final class TenantScopedJdbc {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public TenantScopedJdbc(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public <T> T inCurrentTenant(Supplier<T> work) {
        // The tenant comes only from TenantContext, never from a parameter.
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return transactions.execute(status -> {
            jdbc.sql("select set_config('app.tenant_id', :tenant, true)")
                    .param("tenant", tenant.value().toString())
                    .query(String.class)
                    .single();
            return work.get();
        });
    }
}
