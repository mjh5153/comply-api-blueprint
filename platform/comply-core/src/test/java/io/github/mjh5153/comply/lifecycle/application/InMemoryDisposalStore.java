package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.lifecycle.domain.TombstoneTarget;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Instant;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * An in-memory disposal store for the lifecycle tests: holds, deletions, audit events and purges as plain state. It
 * mirrors the adapter's contract: an unknown tenant is TENANT_NOT_FOUND, and {@link #inLock} is true only inside
 * {@code withTenantLock}.
 */
@Implements({"DATA-15", "DATA-26", "INV-14"})
final class InMemoryDisposalStore implements DisposalStore {
    record Audit(String action, String actor, Instant at, Map<String, String> attributes) {
    }

    static final class Tenant implements TenantDisposal {
        TenantStatus status = TenantStatus.ACTIVE;
        final Map<UUID, LegalHold> holds = new LinkedHashMap<>();
        Optional<TenantDeletion> deletion = Optional.empty();
        final List<Audit> audits = new ArrayList<>();
        final List<DisposalStep> purges = new ArrayList<>();
        final Map<DisposalStep, RuntimeException> failOnce = new EnumMap<>(DisposalStep.class);
        final List<TenantDeletion> saved = new ArrayList<>();
        boolean activeScans;
        long auditCount = 42;

        @Override
        public TenantStatus status() {
            return status;
        }

        @Override
        public Optional<LegalHold> activeHold() {
            return holds.values().stream().filter(LegalHold::active).findFirst();
        }

        @Override
        public Optional<LegalHold> hold(UUID holdId) {
            return Optional.ofNullable(holds.get(holdId));
        }

        @Override
        public long deleteExpiredOutbox(Instant publishedBefore) {
            return 0;
        }

        @Override
        public long deleteExpiredIdempotencyKeys(Instant createdBefore) {
            return 0;
        }

        @Override
        public long deleteExpiredExplanations(Instant createdBefore) {
            return 0;
        }

        @Override
        public long deleteExpiredUsage(YearMonth before) {
            return 0;
        }

        @Override
        public List<UUID> terminalScansEndedBefore(Instant cutoff) {
            return List.of();
        }

        @Override
        public void deleteScan(UUID scanId) {
        }

        @Override
        public List<UUID> disposableScopeVersions(Instant supersededBefore) {
            return List.of();
        }

        @Override
        public void deleteScopeVersion(UUID scopeVersionId) {
        }

        @Override
        public List<UUID> disposableContextVersions(Instant supersededBefore) {
            return List.of();
        }

        @Override
        public void deleteContextVersion(UUID contextVersionId) {
        }

        @Override
        public void tombstone(TombstoneTarget target, Instant at, String actorRef) {
        }

        @Override
        public boolean hasActiveScans() {
            return activeScans;
        }

        @Override
        public Optional<TenantDeletion> deletion() {
            return deletion;
        }

        @Override
        public void saveDeletion(TenantDeletion next) {
            deletion = Optional.of(next);
            saved.add(next);
        }

        @Override
        public long purge(DisposalStep step) {
            RuntimeException failure = failOnce.remove(step);
            if (failure != null) {
                throw failure;
            }
            purges.add(step);
            return step.ordinal() + 1;
        }

        @Override
        public long auditEventCount() {
            return auditCount;
        }

        @Override
        public void insertHold(LegalHold hold) {
            holds.put(hold.holdId(), hold);
        }

        @Override
        public void releaseHold(UUID holdId, Instant at, String actorRef) {
            LegalHold h = holds.get(holdId);
            holds.put(holdId, new LegalHold(h.holdId(), h.reasonCode(), h.placedAt(), h.placedBy(), Optional.of(at),
                    Optional.of(actorRef)));
        }

        @Override
        public void markDeletionRequested() {
            status = TenantStatus.DELETION_REQUESTED;
        }

        @Override
        public void audit(String action, String actorRef, Instant at, Map<String, String> attributes) {
            audits.add(new Audit(action, actorRef, at, attributes));
        }

        List<String> auditActions() {
            return audits.stream().map(Audit::action).toList();
        }
    }

    final Map<UUID, Tenant> tenants = new LinkedHashMap<>();
    final List<String> events = new ArrayList<>();
    boolean inLock;

    Tenant add() {
        return add(UUID.randomUUID());
    }

    Tenant add(UUID id) {
        Tenant t = new Tenant();
        tenants.put(id, t);
        return t;
    }

    UUID idOf(Tenant tenant) {
        return tenants.entrySet().stream().filter(e -> e.getValue() == tenant).findFirst().orElseThrow().getKey();
    }

    @Override
    public List<UUID> tenantIds() {
        return new ArrayList<>(tenants.keySet());
    }

    @Override
    public List<UUID> tenantIdsWithDeletionRequested() {
        List<UUID> ids = new ArrayList<>();
        tenants.forEach((id, t) -> {
            if (t.status == TenantStatus.DELETION_REQUESTED) {
                ids.add(id);
            }
        });
        return ids;
    }

    @Override
    public <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work) {
        Tenant t = tenants.get(tenantId);
        if (t == null) {
            throw new LifecycleException(LifecycleError.TENANT_NOT_FOUND);
        }
        events.add("lock");
        inLock = true;
        try {
            return work.apply(t);
        } finally {
            inLock = false;
        }
    }

    @Override
    public long deleteAgentRecordsEndedBefore(Instant cutoff) {
        return 0;
    }
}
