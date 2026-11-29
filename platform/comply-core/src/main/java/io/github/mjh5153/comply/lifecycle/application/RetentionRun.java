package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DeletionState;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.RunSummary;
import io.github.mjh5153.comply.lifecycle.domain.StepOutcome;
import io.github.mjh5153.comply.lifecycle.domain.StepRecord;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.lifecycle.domain.TombstoneTarget;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * One retention run. Per tenant, in one transaction under the tenant lock: skip the tenant if a legal hold is active
 * (INV-14); then outbox, idempotency keys, explanations, scans (each tombstoned first), scope versions, context versions
 * and usage months. Then the shared agent records once. A policy with no duration is recorded NO_DURATION and nothing is
 * called for it (DATA-14). A failing tenant is rolled back alone; the run goes on and ends as RETENTION_FAILED. Only ids
 * and counts are tombstoned or reported (DATA-28).
 */
@Implements({"DATA-14", "DATA-28", "INV-14", "TEST-13"})
public final class RetentionRun {
    private static final List<DispositionPolicyId> RUN_POLICIES = List.of(DispositionPolicyId.POL_OUTBOX,
            DispositionPolicyId.POL_OPS_ATTEMPT, DispositionPolicyId.POL_TENANT_RESULT);

    private final DisposalStore store;
    private final DispositionPolicies policies;
    private final DispositionTelemetry telemetry;
    private final Clock clock;
    private final DerivedCopyRegistry registry;

    public RetentionRun(DisposalStore store, DispositionPolicies policies, DispositionTelemetry telemetry,
            Clock clock) {
        this(store, policies, telemetry, clock, new DerivedCopyRegistry());
    }

    public RetentionRun(DisposalStore store, DispositionPolicies policies, DispositionTelemetry telemetry,
            Clock clock, DerivedCopyRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.store = Objects.requireNonNull(store, "store");
        this.policies = Objects.requireNonNull(policies, "policies");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public RunSummary run(String actorRef) {
        Instant now = clock.instant();
        Map<DispositionPolicyId, Map<DispositionOutcome, Long>> records = new EnumMap<>(DispositionPolicyId.class);
        Optional<Duration> outbox = policies.duration(DispositionPolicyId.POL_OUTBOX);
        Optional<Duration> ops = policies.duration(DispositionPolicyId.POL_OPS_ATTEMPT);
        Optional<Duration> result = policies.duration(DispositionPolicyId.POL_TENANT_RESULT);

        int visited = 0;
        int held = 0;
        boolean failed = false;
        for (UUID tenantId : store.tenantIds()) {
            visited++;
            try {
                // Counted into a local map and merged only on commit: a rolled-back tenant disposed nothing.
                Map<DispositionPolicyId, Map<DispositionOutcome, Long>> local = new EnumMap<>(DispositionPolicyId.class);
                boolean wasHeld = store.withTenantLock(tenantId,
                        tenant -> disposeTenant(tenant, now, actorRef, outbox, ops, result, local));
                local.forEach((p, byOutcome) -> byOutcome.forEach((o, n) -> add(records, p, o, n)));
                if (wasHeld) {
                    held++;
                }
            } catch (RuntimeException e) {
                failed = true;
                telemetry.tenantFailed(new TenantId(tenantId), e.getClass().getSimpleName());
            }
        }

        if (ops.isPresent()) {
            try {
                add(records, DispositionPolicyId.POL_OPS_ATTEMPT, DispositionOutcome.DISPOSED,
                        store.deleteAgentRecordsEndedBefore(now.minus(ops.get())));
            } catch (RuntimeException e) {
                failed = true;
                telemetry.catalogFailed(e.getClass().getSimpleName());
            }
        }

        int[] advanced = {0};
        failed |= advanceDeletions(actorRef, now, records, advanced);

        for (Map.Entry<DispositionPolicyId, Map<DispositionOutcome, Long>> p : records.entrySet()) {
            for (Map.Entry<DispositionOutcome, Long> o : p.getValue().entrySet()) {
                telemetry.records(p.getKey(), o.getKey(), o.getValue());
            }
        }
        if (failed) {
            throw new LifecycleException(LifecycleError.RETENTION_FAILED);
        }
        return new RunSummary(now, records, visited, held, advanced[0]);
    }

    private enum Progress { DONE, STEPPED, BLOCKED, WAITING, NEED_CACHES }

    /**
     * Advances every requested deletion as far as it can go (DATA-15, DATA-26): one step per transaction under the tenant
     * lock, so a failed step leaves the earlier ones committed and the next run resumes. A legal hold stops the tenant
     * (INV-14); active scans make it wait. The derived copies are purged outside any transaction. Returns true when a
     * tenant failed.
     */
    private boolean advanceDeletions(String actorRef, Instant now,
            Map<DispositionPolicyId, Map<DispositionOutcome, Long>> records, int[] advanced) {
        boolean failed = false;
        for (UUID tenantId : store.tenantIdsWithDeletionRequested()) {
            boolean stepped = false;
            try {
                boolean cachesPurged = false;
                while (true) {
                    boolean purgedNow = cachesPurged;
                    Progress p = store.withTenantLock(tenantId, tenant -> advanceOne(tenant, tenantId.toString(), now, actorRef, purgedNow));
                    if (p == Progress.NEED_CACHES) {
                        TenantId id = new TenantId(tenantId);
                        registry.all().forEach(c -> c.purge(id));
                        cachesPurged = true;
                        continue;
                    }
                    if (p == Progress.STEPPED) {
                        stepped = true;
                        cachesPurged = false;
                        continue;
                    }
                    if (p == Progress.BLOCKED) {
                        add(records, DispositionPolicyId.POL_TENANT_RESULT, DispositionOutcome.BLOCKED_BY_HOLD, 1);
                    } else if (p == Progress.WAITING) {
                        add(records, DispositionPolicyId.POL_TENANT_RESULT, DispositionOutcome.WAITING_FOR_ACTIVE_SCANS, 1);
                    }
                    break;
                }
            } catch (RuntimeException e) {
                failed = true;
                telemetry.tenantFailed(new TenantId(tenantId), e.getClass().getSimpleName());
            }
            if (stepped) {
                advanced[0]++;
            }
        }
        return failed;
    }

    private Progress advanceOne(TenantDisposal tenant, String tenantRef, Instant now, String actorRef, boolean cachesPurged) {
        Optional<TenantDeletion> found = tenant.deletion();
        if (found.isEmpty() || found.get().state() == DeletionState.COMPLETE) {
            return Progress.DONE;
        }
        TenantDeletion deletion = found.get();
        if (tenant.activeHold().isPresent()) {
            return Progress.BLOCKED;
        }
        if (deletion.state() == DeletionState.PURGED) {
            TenantDeletion next = deletion.completeIfBackupsExpired(now);
            if (next.state() == DeletionState.COMPLETE) {
                tenant.saveDeletion(next);
                tenant.audit("tenant.deletion_completed", actorRef, now, Map.of("targetType", "tenant",
                        "targetRef", tenantRef));
                return Progress.STEPPED;
            }
            return Progress.DONE;
        }
        if (tenant.hasActiveScans()) {
            return Progress.WAITING;
        }
        Optional<DisposalStep> step = deletion.nextStep();
        if (step.isEmpty()) {
            tenant.saveDeletion(deletion.purged(now, policies.backupRetention()));
            tenant.audit("tenant.purged", actorRef, now, Map.of("targetType", "tenant", "targetRef", tenantRef));
            return Progress.STEPPED;
        }
        StepRecord record;
        switch (step.get()) {
            case CACHES:
                if (!cachesPurged) {
                    return Progress.NEED_CACHES;
                }
                record = new StepRecord(DisposalStep.CACHES, StepOutcome.DONE, registry.all().size(),
                        registry.all().stream().map(DerivedCopy::name).collect(Collectors.joining(",")));
                break;
            case EXPORTS:
                record = new StepRecord(DisposalStep.EXPORTS, StepOutcome.NOT_APPLICABLE, 0,
                        "no export feature exists in this release");
                break;
            case SHARED_EVIDENCE:
                record = new StepRecord(DisposalStep.SHARED_EVIDENCE, StepOutcome.NOT_TENANT_DATA, 0, "");
                break;
            case AUDIT:
                record = new StepRecord(DisposalStep.AUDIT, StepOutcome.RETAINED, tenant.auditEventCount(),
                        "retained under POL-AUDIT");
                break;
            default:
                record = new StepRecord(step.get(), StepOutcome.DONE, tenant.purge(step.get()), "");
                break;
        }
        tenant.saveDeletion(deletion.record(record));
        return Progress.STEPPED;
    }

    /** Returns true when the tenant was skipped for a legal hold. */
    private boolean disposeTenant(TenantDisposal tenant, Instant now, String actorRef, Optional<Duration> outbox,
            Optional<Duration> ops, Optional<Duration> result,
            Map<DispositionPolicyId, Map<DispositionOutcome, Long>> records) {
        if (tenant.activeHold().isPresent()) {
            for (DispositionPolicyId p : RUN_POLICIES) {
                add(records, p, DispositionOutcome.BLOCKED_BY_HOLD, 1);
            }
            return true;
        }

        if (outbox.isPresent()) {
            add(records, DispositionPolicyId.POL_OUTBOX, DispositionOutcome.DISPOSED,
                    tenant.deleteExpiredOutbox(now.minus(outbox.get())));
        } else {
            add(records, DispositionPolicyId.POL_OUTBOX, DispositionOutcome.NO_DURATION, 1);
        }

        if (ops.isPresent()) {
            add(records, DispositionPolicyId.POL_OPS_ATTEMPT, DispositionOutcome.DISPOSED,
                    tenant.deleteExpiredIdempotencyKeys(now.minus(ops.get())));
        } else {
            add(records, DispositionPolicyId.POL_OPS_ATTEMPT, DispositionOutcome.NO_DURATION, 1);
        }

        if (result.isPresent()) {
            Instant cutoff = now.minus(result.get());
            long disposed = tenant.deleteExpiredExplanations(cutoff);
            for (UUID scan : tenant.terminalScansEndedBefore(cutoff)) {
                tenant.tombstone(new TombstoneTarget("scan", scan, DispositionPolicyId.POL_TENANT_RESULT, "RETENTION"),
                        now, actorRef);
                tenant.deleteScan(scan);
                disposed++;
            }
            for (UUID scope : tenant.disposableScopeVersions(cutoff)) {
                tenant.tombstone(new TombstoneTarget("assessment_scope_version", scope,
                        DispositionPolicyId.POL_TENANT_RESULT, "SUPERSEDED"), now, actorRef);
                tenant.deleteScopeVersion(scope);
                disposed++;
            }
            for (UUID context : tenant.disposableContextVersions(cutoff)) {
                tenant.tombstone(new TombstoneTarget("operating_context_version", context,
                        DispositionPolicyId.POL_TENANT_RESULT, "SUPERSEDED"), now, actorRef);
                tenant.deleteContextVersion(context);
                disposed++;
            }
            add(records, DispositionPolicyId.POL_TENANT_RESULT, DispositionOutcome.DISPOSED, disposed);
        } else {
            add(records, DispositionPolicyId.POL_TENANT_RESULT, DispositionOutcome.NO_DURATION, 1);
        }

        if (ops.isPresent()) {
            // Months strictly before the cutoff's month go, but the current and the previous month always stay.
            YearMonth cutoffMonth = YearMonth.from(now.minus(ops.get()).atOffset(ZoneOffset.UTC));
            YearMonth previous = YearMonth.from(now.atOffset(ZoneOffset.UTC)).minusMonths(1);
            YearMonth before = cutoffMonth.isBefore(previous) ? cutoffMonth : previous;
            add(records, DispositionPolicyId.POL_OPS_ATTEMPT, DispositionOutcome.DISPOSED,
                    tenant.deleteExpiredUsage(before));
        }
        return false;
    }

    private static void add(Map<DispositionPolicyId, Map<DispositionOutcome, Long>> records, DispositionPolicyId policy,
            DispositionOutcome outcome, long count) {
        records.computeIfAbsent(policy, k -> new EnumMap<>(DispositionOutcome.class)).merge(outcome, count, Long::sum);
    }
}
