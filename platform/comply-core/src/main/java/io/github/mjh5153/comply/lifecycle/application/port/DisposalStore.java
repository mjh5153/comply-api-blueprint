package io.github.mjh5153.comply.lifecycle.application.port;

import io.github.mjh5153.comply.Implements;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * The disposer's view of the store (DEC-DISPOSER-ROLE). Everything per tenant runs inside one transaction that holds the
 * tenant row lock, so a legal hold placed meanwhile waits for the run to commit (INV-14).
 */
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "INV-14"})
public interface DisposalStore {
    /** Every tenant id, read before any tenant lock is taken. */
    List<UUID> tenantIds();

    /** Ids of the tenants whose status is DELETION_REQUESTED, read before any tenant lock is taken (DATA-15). */
    List<UUID> tenantIdsWithDeletionRequested();

    /** Runs {@code work} in one transaction bound to the tenant, holding the tenant row lock. */
    <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work);

    /** Shared catalog records of agent runs that ended before the cutoff; returns the rows deleted. */
    long deleteAgentRecordsEndedBefore(Instant cutoff);
}
