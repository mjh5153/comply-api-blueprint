package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Requests a tenant's deletion and reports its steps (DATA-15). The request is refused under an active legal hold
 * (INV-14) and for the operator tenant (human ruling 2026-11-29); a repeat returns the existing deletion. The
 * purge itself runs in the retention run.
 */
@Implements({"DATA-15", "INV-14"})
public final class TenantDeletionService {
    public record Requested(TenantDeletion deletion, boolean created) {
    }

    private final DisposalStore store;
    private final Clock clock;
    private final Optional<UUID> operatorTenant;

    /** {@code operatorTenantId} is the configured operator tenant; blank or malformed means none is configured. */
    public TenantDeletionService(DisposalStore store, Clock clock, String operatorTenantId) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.operatorTenant = parse(operatorTenantId);
    }

    private static Optional<UUID> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value.trim()));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public Requested request(String tenantId, String actorRef) {
        UUID tenant = LegalHolds.tenant(tenantId);
        if (operatorTenant.isPresent() && operatorTenant.get().equals(tenant)) {
            throw new LifecycleException(LifecycleError.OPERATOR_TENANT_NOT_DELETABLE);
        }
        return store.withTenantLock(tenant, t -> {
            if (t.activeHold().isPresent()) {
                throw new LifecycleException(LifecycleError.LEGAL_HOLD);
            }
            var existing = t.deletion();
            if (existing.isPresent()) {
                return new Requested(existing.get(), false);
            }
            Instant at = clock.instant();
            t.markDeletionRequested();
            TenantDeletion deletion = TenantDeletion.requested(at, actorRef);
            t.saveDeletion(deletion);
            t.audit("tenant.deletion_requested", actorRef, at,
                    Map.of("targetType", "tenant", "targetRef", tenant.toString()));
            return new Requested(deletion, true);
        });
    }

    public TenantDeletion report(String tenantId) {
        UUID tenant = LegalHolds.tenant(tenantId);
        return store.withTenantLock(tenant,
                t -> t.deletion().orElseThrow(() -> new LifecycleException(LifecycleError.DELETION_NOT_FOUND)));
    }
}
