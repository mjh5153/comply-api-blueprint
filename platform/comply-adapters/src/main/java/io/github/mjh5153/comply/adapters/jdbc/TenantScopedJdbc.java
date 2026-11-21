package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Opens a transaction and binds app.tenant_id transaction-locally from TenantContext (SEC-04). The tenant is also
 * recorded as a transaction resource, so a transaction is only ever joined when it was opened by this class for the
 * same tenant: an outer transaction that was not opened here is rejected, because set_config would otherwise
 * overwrite (and leave behind) the tenant of whatever the outer transaction already did.
 */
@Implements({"SEC-04", "SEC-03"})
public final class TenantScopedJdbc {
    private static final Object TENANT_KEY = new Object();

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
            if (!status.isNewTransaction()) {
                // Joined an existing transaction: allowed only if this class opened it for the same tenant.
                // Rejected before any SQL; set_config is not repeated (it is already in force).
                requireBoundTo(tenant);
                return work.get();
            }
            TransactionSynchronizationManager.bindResource(TENANT_KEY, tenant);
            try {
                jdbc.sql("select set_config('app.tenant_id', :tenant, true)")
                        .param("tenant", tenant.value().toString())
                        .query(String.class)
                        .single();
                return work.get();
            } finally {
                TransactionSynchronizationManager.unbindResource(TENANT_KEY);
            }
        });
    }

    /**
     * Fails closed unless the current transaction was opened by {@link #inCurrentTenant} for the given tenant.
     * No transaction, or a transaction this class did not open: IllegalStateException (a programming error, the
     * database tenant binding cannot be trusted). Bound to another tenant: CrossTenantAccessException.
     */
    static void requireBoundTo(TenantId tenant) {
        Object bound = TransactionSynchronizationManager.isActualTransactionActive()
                ? TransactionSynchronizationManager.getResource(TENANT_KEY)
                : null;
        if (bound == null) {
            throw new IllegalStateException("tenant-bound writes must run inside a tenant transaction");
        }
        if (!bound.equals(tenant)) {
            throw new CrossTenantAccessException();
        }
    }
}
