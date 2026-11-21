package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.CrossTenantAccessException;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Opens a transaction and binds app.tenant_id transaction-locally from TenantContext (SEC-04).
 *
 * <p>The tenant is also recorded as an immutable binding of (DataSource, connection holder, tenant) taken from the
 * transaction this class opened. {@link #requireBoundTo} accepts a call only when the DataSource is the bound one and
 * the connection holder currently bound to that DataSource is the very holder the tenant was set on, so a write on
 * another connection (a suspended-and-replaced REQUIRES_NEW transaction, or another DataSource) is rejected before any
 * SQL instead of silently running without set_config.
 *
 * <p>Transaction contract:
 * <ul>
 * <li>{@code inCurrentTenant} is the only tenant transaction boundary. A transaction is joined only when this class
 * opened it for the same tenant; an outer transaction opened elsewhere is rejected, because set_config would
 * otherwise overwrite (and leave behind) the tenant of whatever the outer transaction already did.</li>
 * <li>No {@code @Transactional} around or inside tenant work (annotations are forbidden by ArchitectureTest).
 * Programmatic propagation inside tenant work: REQUIRED and NESTED are accepted and safe (the same connection
 * holder is used, and set_config ran before any savepoint, so the tenant setting survives a savepoint rollback).
 * REQUIRES_NEW is rejected by the binding check. NOT_SUPPORTED, or opening a second tenant transaction inside one
 * (which suspends the first), fails closed with "tenant transaction already open" before any SQL or work.</li>
 * <li>No tenant writes from transaction synchronizations or after-commit hooks: the binding is removed before
 * commit, so such writes fail closed. Run a fresh {@code inCurrentTenant} after it returns.</li>
 * <li>The private transaction manager built by {@link JdbcAdapters} does not receive Spring Boot's
 * TransactionManagerCustomizers.</li>
 * </ul>
 */
@Implements({"SEC-04", "SEC-03"})
public final class TenantScopedJdbc {
    private static final Object TENANT_KEY = new Object();

    private record Binding(DataSource dataSource, Object holder, TenantId tenant) {}

    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public TenantScopedJdbc(DataSource dataSource, PlatformTransactionManager transactionManager) {
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
        this.transactions = new TransactionTemplate(transactionManager);
    }

    public <T> T inCurrentTenant(Supplier<T> work) {
        // The tenant comes only from TenantContext, never from a parameter.
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return transactions.execute(status -> {
            if (!status.isNewTransaction()) {
                // Joined an existing transaction: allowed only if this class opened it, on this connection, for the
                // same tenant. Rejected before any SQL; set_config is not repeated (it is already in force).
                requireBoundTo(dataSource, tenant);
                return work.get();
            }
            Object holder = TransactionSynchronizationManager.getResource(dataSource);
            if (holder == null) {
                throw new IllegalStateException("transaction manager is not bound to the tenant DataSource");
            }
            if (TransactionSynchronizationManager.hasResource(TENANT_KEY)) {
                // Reached only when a tenant transaction is already open on this thread but the new transaction is
                // not a join (for example PROPAGATION_NOT_SUPPORTED suspended it). Fail closed, clearly.
                throw new IllegalStateException(
                        "tenant transaction already open on this thread; do not open a second tenant transaction"
                                + " (for example inside NOT_SUPPORTED) inside inCurrentTenant");
            }
            TransactionSynchronizationManager.bindResource(TENANT_KEY,new Binding(dataSource, holder, tenant));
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
     * Fails closed unless the current transaction, on the given DataSource, is the one {@link #inCurrentTenant}
     * opened. No binding, another DataSource, or another connection holder (for example after REQUIRES_NEW):
     * IllegalStateException (a programming error, the database tenant binding cannot be trusted). Bound to another
     * tenant: CrossTenantAccessException.
     */
    static void requireBoundTo(DataSource caller, TenantId tenant) {
        Object resource = TransactionSynchronizationManager.isActualTransactionActive()
                ? TransactionSynchronizationManager.getResource(TENANT_KEY)
                : null;
        if (!(resource instanceof Binding binding)
                || binding.dataSource() != caller
                || TransactionSynchronizationManager.getResource(binding.dataSource()) != binding.holder()) {
            throw new IllegalStateException("tenant-bound writes must run inside a tenant transaction");
        }
        if (!binding.tenant().equals(tenant)) {
            throw new CrossTenantAccessException();
        }
    }
}
