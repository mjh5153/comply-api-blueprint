package io.github.mjh5153.comply.lifecycle.domain;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** A tenant's deletion: steps recorded one at a time, PURGED after the last data step, COMPLETE once backups expire. */
@Implements({"DATA-15", "DATA-26"})
public record TenantDeletion(DeletionState state, Instant requestedAt, String requestedBy, Optional<Instant> purgedAt,
        Optional<Instant> completedAt, Optional<Instant> backupsExpireAt, List<StepRecord> steps) {

    public TenantDeletion {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(requestedAt, "requestedAt");
        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("requestedBy is required");
        }
        steps = List.copyOf(steps);
    }

    public static TenantDeletion requested(Instant at, String actorRef) {
        return new TenantDeletion(DeletionState.REQUESTED, at, actorRef, Optional.empty(), Optional.empty(),
                Optional.empty(), List.of());
    }

    /** The first purge step not yet recorded; BACKUPS is recorded by {@link #purged}. */
    public Optional<DisposalStep> nextStep() {
        if (state != DeletionState.REQUESTED) {
            return Optional.empty();
        }
        return Arrays.stream(DisposalStep.values())
                .filter(s -> s != DisposalStep.BACKUPS && step(s).isEmpty())
                .findFirst();
    }

    public Optional<StepRecord> step(DisposalStep s) {
        return steps.stream().filter(r -> r.step() == s).findFirst();
    }

    public TenantDeletion record(StepRecord r) {
        if (state != DeletionState.REQUESTED || step(r.step()).isPresent()) {
            throw new IllegalStateException("step " + r.step() + " cannot be recorded in " + state);
        }
        List<StepRecord> next = new ArrayList<>(steps);
        next.add(r);
        return new TenantDeletion(state, requestedAt, requestedBy, purgedAt, completedAt, backupsExpireAt, next);
    }

    public TenantDeletion purged(Instant at, Optional<Duration> backupRetention) {
        if (state != DeletionState.REQUESTED) {
            throw new IllegalStateException("only a requested deletion can be purged");
        }
        Optional<Instant> expires = backupRetention.map(at::plus);
        StepRecord backups = expires
                .map(e -> new StepRecord(DisposalStep.BACKUPS, StepOutcome.RETAINED, 0, "expires " + e))
                .orElseGet(() -> new StepRecord(DisposalStep.BACKUPS, StepOutcome.RETAINED, 0,
                        "backup expiry unknown: comply.disposition.backup-retention is not configured"));
        List<StepRecord> next = new ArrayList<>(steps);
        next.removeIf(r -> r.step() == DisposalStep.BACKUPS);
        next.add(backups);
        return new TenantDeletion(DeletionState.PURGED, requestedAt, requestedBy, Optional.of(at), Optional.empty(),
                expires, next);
    }

    public TenantDeletion completeIfBackupsExpired(Instant now) {
        if (state != DeletionState.PURGED || backupsExpireAt.isEmpty() || !now.isAfter(backupsExpireAt.get())) {
            return this;
        }
        return new TenantDeletion(DeletionState.COMPLETE, requestedAt, requestedBy, purgedAt, Optional.of(now),
                backupsExpireAt, steps);
    }
}
