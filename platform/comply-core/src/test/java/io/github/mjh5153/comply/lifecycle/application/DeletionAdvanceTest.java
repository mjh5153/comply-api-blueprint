package io.github.mjh5153.comply.lifecycle.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.lifecycle.domain.DeletionState;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.RunSummary;
import io.github.mjh5153.comply.lifecycle.domain.StepOutcome;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The deletion half of the retention run: step order, resume, hold, active scans, derived copies, backups. */
@Implements({"DATA-15", "DATA-26", "INV-14"})
class DeletionAdvanceTest {
    private static final Instant NOW = Instant.parse("2026-11-29T00:00:00Z");

    private final InMemoryDisposalStore store = new InMemoryDisposalStore();
    private final DerivedCopyRegistry registry = new DerivedCopyRegistry();
    private final RetentionRunTest.RecordingTelemetry telemetry = new RetentionRunTest.RecordingTelemetry();
    private final List<String> purgedCopies = new ArrayList<>();

    private RetentionRun run(String backupRetention) {
        return new RetentionRun(store, DispositionPolicies.of(Map.of(), backupRetention), telemetry,
                Clock.fixed(NOW, ZoneOffset.UTC), registry);
    }

    private InMemoryDisposalStore.Tenant requested() {
        InMemoryDisposalStore.Tenant t = store.add();
        t.status = io.github.mjh5153.comply.tenancy.domain.TenantStatus.DELETION_REQUESTED;
        t.deletion = Optional.of(TenantDeletion.requested(NOW, "op-1"));
        return t;
    }

    @Test
    @Tag("DATA-15")
    void DATA15_runPurgesEveryStepInOrderAndRecordsTheReport() {
        registry.register(new DerivedCopy() {
            public String name() {
                return "copy_a";
            }

            public void rebuild(String v) {
            }

            public void invalidate(String k) {
            }

            public void purge(TenantId t) {
                purgedCopies.add("copy_a");
            }
        });
        InMemoryDisposalStore.Tenant t = requested();

        RunSummary summary = run("P35D").run("op-2");

        TenantDeletion d = t.deletion.orElseThrow();
        assertThat(d.state()).isEqualTo(DeletionState.PURGED);
        assertThat(summary.deletionsAdvanced()).isEqualTo(1);
        assertThat(t.purges).containsExactly(DisposalStep.RESULTS, DisposalStep.EXPLANATIONS, DisposalStep.SCANS,
                DisposalStep.CONTEXT_AND_SCOPE, DisposalStep.USAGE);
        assertThat(purgedCopies).containsExactly("copy_a");
        assertThat(d.step(DisposalStep.CACHES).orElseThrow().note()).isEqualTo("copy_a");
        assertThat(d.step(DisposalStep.EXPORTS).orElseThrow().outcome()).isEqualTo(StepOutcome.NOT_APPLICABLE);
        assertThat(d.step(DisposalStep.SHARED_EVIDENCE).orElseThrow().outcome()).isEqualTo(StepOutcome.NOT_TENANT_DATA);
        assertThat(d.step(DisposalStep.AUDIT).orElseThrow().count()).isEqualTo(42);
        assertThat(d.backupsExpireAt()).hasValue(NOW.plus(Duration.ofDays(35)));
        assertThat(t.auditActions()).containsExactly("tenant.purged");
    }

    @Test
    @Tag("INV-14")
    void INV14_activeHoldStopsTheDeletionBeforeAnyStep() {
        InMemoryDisposalStore.Tenant t = requested();
        t.holds.put(UUID.randomUUID(), new LegalHold(UUID.randomUUID(), "LITIGATION", NOW, "op", Optional.empty(),
                Optional.empty()));

        RunSummary summary = run("P35D").run("op-2");

        assertThat(t.purges).isEmpty();
        assertThat(t.deletion.orElseThrow().steps()).isEmpty();
        assertThat(RetentionRunTest.count(summary, DispositionPolicyId.POL_TENANT_RESULT,
                DispositionOutcome.BLOCKED_BY_HOLD)).isGreaterThanOrEqualTo(1);
    }

    @Test
    @Tag("DATA-15")
    void DATA15_activeScansMakeTheDeletionWait() {
        InMemoryDisposalStore.Tenant t = requested();
        t.activeScans = true;

        RunSummary summary = run("P35D").run("op-2");

        assertThat(t.purges).isEmpty();
        assertThat(RetentionRunTest.count(summary, DispositionPolicyId.POL_TENANT_RESULT,
                DispositionOutcome.WAITING_FOR_ACTIVE_SCANS)).isEqualTo(1);
    }

    @Test
    @Tag("DATA-15")
    void DATA15_aFailedStepResumesOnTheNextRun() {
        InMemoryDisposalStore.Tenant t = requested();
        t.failOnce.put(DisposalStep.SCANS, new IllegalStateException("boom"));
        RetentionRun run = run("P35D");

        assertThatThrownBy(() -> run.run("op-2")).isInstanceOf(LifecycleException.class)
                .extracting(e -> ((LifecycleException) e).error()).isEqualTo(LifecycleError.RETENTION_FAILED);
        assertThat(t.deletion.orElseThrow().step(DisposalStep.EXPLANATIONS)).isPresent();
        assertThat(t.deletion.orElseThrow().step(DisposalStep.SCANS)).isEmpty();
        assertThat(telemetry.failures).containsExactly("IllegalStateException");

        run.run("op-2");
        assertThat(t.deletion.orElseThrow().state()).isEqualTo(DeletionState.PURGED);
        assertThat(t.purges).containsExactly(DisposalStep.RESULTS, DisposalStep.EXPLANATIONS, DisposalStep.SCANS,
                DisposalStep.CONTEXT_AND_SCOPE, DisposalStep.USAGE);
    }

    @Test
    @Tag("DATA-26")
    void DATA26_purgedDeletionCompletesOnlyOnceBackupsExpire() {
        InMemoryDisposalStore.Tenant t = requested();
        run("P35D").run("op-2");
        assertThat(t.deletion.orElseThrow().state()).isEqualTo(DeletionState.PURGED);

        new RetentionRun(store, DispositionPolicies.of(Map.of(), "P35D"), telemetry,
                Clock.fixed(NOW.plus(Duration.ofDays(36)), ZoneOffset.UTC), registry).run("op-2");

        assertThat(t.deletion.orElseThrow().state()).isEqualTo(DeletionState.COMPLETE);
        assertThat(t.auditActions()).containsExactly("tenant.purged", "tenant.deletion_completed");
    }
}
