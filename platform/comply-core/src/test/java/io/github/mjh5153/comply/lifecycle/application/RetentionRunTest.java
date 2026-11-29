package io.github.mjh5153.comply.lifecycle.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DisposalStore;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.application.port.TenantDisposal;
import io.github.mjh5153.comply.lifecycle.domain.DisposalStep;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.lifecycle.domain.LegalHold;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleError;
import io.github.mjh5153.comply.lifecycle.domain.LifecycleException;
import io.github.mjh5153.comply.lifecycle.domain.RunSummary;
import io.github.mjh5153.comply.lifecycle.domain.TenantDeletion;
import io.github.mjh5153.comply.lifecycle.domain.TombstoneTarget;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.domain.TenantStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The retention run over an in-memory store: cutoffs, order, holds and tombstones, never a database. */
@Implements({"DATA-14", "DATA-28", "INV-14", "TEST-13"})
class RetentionRunTest {
    static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    static DispositionPolicies all(String outbox, String ops, String result) {
        Map<DispositionPolicyId, String> m = new EnumMap<>(DispositionPolicyId.class);
        m.put(DispositionPolicyId.POL_OUTBOX, outbox);
        m.put(DispositionPolicyId.POL_OPS_ATTEMPT, ops);
        m.put(DispositionPolicyId.POL_TENANT_RESULT, result);
        return DispositionPolicies.of(m);
    }

    /** What one tenant's transaction saw. */
    static final class FakeTenant implements TenantDisposal {
        final List<String> calls = new ArrayList<>();
        final Map<String, Instant> cutoffs = new LinkedHashMap<>();
        final List<TombstoneTarget> tombstones = new ArrayList<>();
        final List<String> tombstoneActors = new ArrayList<>();
        Optional<LegalHold> hold = Optional.empty();
        List<UUID> scans = List.of();
        List<UUID> scopes = List.of();
        List<UUID> contexts = List.of();
        YearMonth usageBefore;
        RuntimeException failAt;

        private void step(String name) {
            calls.add(name);
            if (failAt != null && name.equals("deleteExpiredKeys")) {
                throw failAt;
            }
        }

        @Override
        public TenantStatus status() {
            return TenantStatus.ACTIVE;
        }

        @Override
        public Optional<LegalHold> activeHold() {
            calls.add("activeHold");
            return hold;
        }

        @Override
        public Optional<LegalHold> hold(UUID holdId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long deleteExpiredOutbox(Instant cutoff) {
            step("deleteExpiredOutbox");
            cutoffs.put("outbox", cutoff);
            return 2;
        }

        @Override
        public long deleteExpiredIdempotencyKeys(Instant cutoff) {
            step("deleteExpiredKeys");
            cutoffs.put("keys", cutoff);
            return 3;
        }

        @Override
        public long deleteExpiredExplanations(Instant cutoff) {
            step("deleteExpiredExplanations");
            cutoffs.put("explanations", cutoff);
            return 5;
        }

        @Override
        public long deleteExpiredUsage(YearMonth before) {
            step("deleteExpiredUsage");
            usageBefore = before;
            return 7;
        }

        @Override
        public List<UUID> terminalScansEndedBefore(Instant cutoff) {
            step("terminalScans");
            cutoffs.put("scans", cutoff);
            return scans;
        }

        @Override
        public void deleteScan(UUID scanId) {
            step("deleteScan");
        }

        @Override
        public List<UUID> disposableScopeVersions(Instant supersededBefore) {
            step("scopeVersions");
            cutoffs.put("scopes", supersededBefore);
            return scopes;
        }

        @Override
        public void deleteScopeVersion(UUID scopeVersionId) {
            step("deleteScopeVersion");
        }

        @Override
        public List<UUID> disposableContextVersions(Instant supersededBefore) {
            step("contextVersions");
            cutoffs.put("contexts", supersededBefore);
            return contexts;
        }

        @Override
        public void deleteContextVersion(UUID contextVersionId) {
            step("deleteContextVersion");
        }

        @Override
        public void tombstone(TombstoneTarget target, Instant at, String actorRef) {
            calls.add("tombstone");
            tombstones.add(target);
            tombstoneActors.add(actorRef);
        }

        @Override
        public boolean hasActiveScans() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TenantDeletion> deletion() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void saveDeletion(TenantDeletion deletion) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long purge(DisposalStep step) {
            throw new UnsupportedOperationException();
        }

        @Override
        public long auditEventCount() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertHold(LegalHold hold) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void releaseHold(UUID holdId, Instant at, String actorRef) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void markDeletionRequested() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void audit(String action, String actorRef, Instant at, Map<String, String> attributes) {
            throw new UnsupportedOperationException();
        }
    }

    static final class FakeStore implements DisposalStore {
        final Map<UUID, FakeTenant> tenants = new LinkedHashMap<>();
        final List<String> order = new ArrayList<>();
        final List<Instant> agentCutoffs = new ArrayList<>();

        FakeTenant add() {
            FakeTenant t = new FakeTenant();
            tenants.put(UUID.randomUUID(), t);
            return t;
        }

        @Override
        public List<UUID> tenantIds() {
            return new ArrayList<>(tenants.keySet());
        }

        @Override
        public List<UUID> tenantIdsWithDeletionRequested() {
            return List.of();
        }

        @Override
        public <T> T withTenantLock(UUID tenantId, Function<TenantDisposal, T> work) {
            order.add("lock");
            return work.apply(tenants.get(tenantId));
        }

        @Override
        public long deleteAgentRecordsEndedBefore(Instant cutoff) {
            order.add("agents");
            agentCutoffs.add(cutoff);
            return 11;
        }
    }

    static final class RecordingTelemetry implements DispositionTelemetry {
        final List<String> records = new ArrayList<>();
        final List<String> failures = new ArrayList<>();

        @Override
        public void records(DispositionPolicyId policy, DispositionOutcome outcome, long count) {
            records.add(policy.id() + ":" + outcome + ":" + count);
        }

        @Override
        public void tenantFailed(TenantId tenant, String failureType) {
            failures.add(failureType);
        }
    }

    static long count(RunSummary s, DispositionPolicyId p, DispositionOutcome o) {
        return s.records().getOrDefault(p, Map.of()).getOrDefault(o, 0L);
    }

    @Test
    @Tag("DATA-14")
    void DATA14_eachPolicyUsesItsOwnCutoff() {
        FakeStore store = new FakeStore();
        FakeTenant t = store.add();
        RetentionRun run = new RetentionRun(store, all("P1D", "P7D", "P30D"), new RecordingTelemetry(), CLOCK);

        run.run("op-1");

        assertThat(t.cutoffs.get("outbox")).isEqualTo(NOW.minus(Duration.ofDays(1)));
        assertThat(t.cutoffs.get("keys")).isEqualTo(NOW.minus(Duration.ofDays(7)));
        assertThat(store.agentCutoffs).containsExactly(NOW.minus(Duration.ofDays(7)));
        assertThat(t.cutoffs.get("scans")).isEqualTo(NOW.minus(Duration.ofDays(30)));
        assertThat(t.cutoffs.get("explanations")).isEqualTo(NOW.minus(Duration.ofDays(30)));
        assertThat(t.cutoffs.get("scopes")).isEqualTo(NOW.minus(Duration.ofDays(30)));
        assertThat(t.cutoffs.get("contexts")).isEqualTo(NOW.minus(Duration.ofDays(30)));
    }

    @Test
    @Tag("DATA-14")
    void DATA14_usageKeepsTheCurrentAndThePreviousMonth() {
        FakeStore store = new FakeStore();
        FakeTenant shortRetention = store.add();
        new RetentionRun(store, all("P1D", "P7D", "P30D"), new RecordingTelemetry(), CLOCK).run("op-1");
        // 2026-11-22 lies in November, but October is the previous month and is kept: months before October go.
        assertThat(shortRetention.usageBefore).isEqualTo(YearMonth.of(2026, 10));

        FakeStore longStore = new FakeStore();
        FakeTenant longRetention = longStore.add();
        new RetentionRun(longStore, all("P1D", "P120D", "P30D"), new RecordingTelemetry(), CLOCK).run("op-1");
        // 120 days before 2026-11-29 is 2026-08-01: only months before August go.
        assertThat(longRetention.usageBefore).isEqualTo(YearMonth.of(2026, 8));
    }

    @Test
    @Tag("DATA-14")
    void DATA14_noDurationRecordsNoDurationAndCallsNothing() {
        FakeStore store = new FakeStore();
        FakeTenant a = store.add();
        FakeTenant b = store.add();
        RetentionRun run = new RetentionRun(store, DispositionPolicies.of(Map.of()), new RecordingTelemetry(), CLOCK);

        RunSummary summary = run.run("op-1");

        assertThat(a.calls).filteredOn(c -> !c.equals("activeHold")).isEmpty();
        assertThat(b.calls).filteredOn(c -> !c.equals("activeHold")).isEmpty();
        assertThat(store.agentCutoffs).isEmpty();
        for (DispositionPolicyId p : List.of(DispositionPolicyId.POL_OUTBOX, DispositionPolicyId.POL_OPS_ATTEMPT,
                DispositionPolicyId.POL_TENANT_RESULT)) {
            assertThat(count(summary, p, DispositionOutcome.NO_DURATION)).isEqualTo(2);
            assertThat(count(summary, p, DispositionOutcome.DISPOSED)).isZero();
        }
        assertThat(summary.tenantsVisited()).isEqualTo(2);
    }

    @Test
    @Tag("INV-14")
    void INV14_heldTenantIsSkippedEntirely() {
        FakeStore store = new FakeStore();
        FakeTenant held = store.add();
        held.hold = Optional.of(new LegalHold(UUID.randomUUID(), "LITIGATION", NOW.minusSeconds(60), "op-0",
                Optional.empty(), Optional.empty()));
        held.scans = List.of(UUID.randomUUID());
        FakeTenant free = store.add();
        RetentionRun run = new RetentionRun(store, all("P1D", "P7D", "P30D"), new RecordingTelemetry(), CLOCK);

        RunSummary summary = run.run("op-1");

        assertThat(held.calls).containsExactly("activeHold");
        assertThat(held.tombstones).isEmpty();
        assertThat(free.calls).contains("deleteExpiredOutbox");
        assertThat(summary.tenantsHeld()).isEqualTo(1);
        assertThat(summary.tenantsVisited()).isEqualTo(2);
        for (DispositionPolicyId p : List.of(DispositionPolicyId.POL_OUTBOX, DispositionPolicyId.POL_OPS_ATTEMPT,
                DispositionPolicyId.POL_TENANT_RESULT)) {
            assertThat(count(summary, p, DispositionOutcome.BLOCKED_BY_HOLD)).isEqualTo(1);
        }
        assertThat(count(summary, DispositionPolicyId.POL_OUTBOX, DispositionOutcome.DISPOSED)).isEqualTo(2);
    }

    @Test
    @Tag("DATA-28")
    void DATA28_eachDisposedScanAndVersionGetsATombstone() {
        FakeStore store = new FakeStore();
        FakeTenant t = store.add();
        UUID scanA = UUID.randomUUID();
        UUID scanB = UUID.randomUUID();
        UUID scope = UUID.randomUUID();
        UUID context = UUID.randomUUID();
        t.scans = List.of(scanA, scanB);
        t.scopes = List.of(scope);
        t.contexts = List.of(context);
        RetentionRun run = new RetentionRun(store, all("P1D", "P7D", "P30D"), new RecordingTelemetry(), CLOCK);

        run.run("op-9");

        assertThat(t.tombstones).containsExactly(
                new TombstoneTarget("scan", scanA, DispositionPolicyId.POL_TENANT_RESULT, "RETENTION"),
                new TombstoneTarget("scan", scanB, DispositionPolicyId.POL_TENANT_RESULT, "RETENTION"),
                new TombstoneTarget("assessment_scope_version", scope, DispositionPolicyId.POL_TENANT_RESULT,
                        "SUPERSEDED"),
                new TombstoneTarget("operating_context_version", context, DispositionPolicyId.POL_TENANT_RESULT,
                        "SUPERSEDED"));
        assertThat(t.tombstoneActors).containsOnly("op-9");
    }

    @Test
    @Tag("DATA-14")
    void DATA14_orderInsideATenantIsFixedAndATombstonePrecedesEachDelete() {
        FakeStore store = new FakeStore();
        FakeTenant t = store.add();
        t.scans = List.of(UUID.randomUUID());
        t.scopes = List.of(UUID.randomUUID());
        t.contexts = List.of(UUID.randomUUID());
        RetentionRun run = new RetentionRun(store, all("P1D", "P7D", "P30D"), new RecordingTelemetry(), CLOCK);

        run.run("op-1");

        assertThat(t.calls).containsExactly("activeHold", "deleteExpiredOutbox", "deleteExpiredKeys",
                "deleteExpiredExplanations", "terminalScans", "tombstone", "deleteScan", "scopeVersions", "tombstone",
                "deleteScopeVersion", "contextVersions", "tombstone", "deleteContextVersion", "deleteExpiredUsage");
        assertThat(store.order).containsExactly("lock", "agents");
    }

    @Test
    @Tag("DATA-14")
    void DATA14_summaryCountsDisposedRecordsPerPolicyAndEmitsThem() {
        FakeStore store = new FakeStore();
        FakeTenant t = store.add();
        t.scans = List.of(UUID.randomUUID(), UUID.randomUUID());
        RecordingTelemetry telemetry = new RecordingTelemetry();
        RetentionRun run = new RetentionRun(store, all("P1D", "P7D", "P30D"), telemetry, CLOCK);

        RunSummary summary = run.run("op-1");

        assertThat(summary.startedAt()).isEqualTo(NOW);
        assertThat(count(summary, DispositionPolicyId.POL_OUTBOX, DispositionOutcome.DISPOSED)).isEqualTo(2);
        // keys 3 + usage 7 + shared agent records 11
        assertThat(count(summary, DispositionPolicyId.POL_OPS_ATTEMPT, DispositionOutcome.DISPOSED)).isEqualTo(21);
        // explanations 5 + two scans
        assertThat(count(summary, DispositionPolicyId.POL_TENANT_RESULT, DispositionOutcome.DISPOSED)).isEqualTo(7);
        assertThat(telemetry.records).contains("POL-OUTBOX:DISPOSED:2", "POL-OPS-ATTEMPT:DISPOSED:21",
                "POL-TENANT-RESULT:DISPOSED:7");
        assertThat(summary.deletionsAdvanced()).isZero();
    }

    @Test
    @Tag("DATA-14")
    void DATA14_aFailingTenantIsRecordedTheRunContinuesAndEndsAsAFailure() {
        FakeStore store = new FakeStore();
        FakeTenant bad = store.add();
        bad.failAt = new IllegalStateException("secret detail that must not be logged");
        FakeTenant good = store.add();
        RecordingTelemetry telemetry = new RecordingTelemetry();
        RetentionRun run = new RetentionRun(store, all("P1D", "P7D", "P30D"), telemetry, CLOCK);

        assertThatThrownBy(() -> run.run("op-1"))
                .isInstanceOf(LifecycleException.class)
                .satisfies(e -> assertThat(((LifecycleException) e).error()).isEqualTo(LifecycleError.RETENTION_FAILED))
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));

        assertThat(good.calls).contains("deleteExpiredOutbox", "deleteExpiredUsage");
        assertThat(telemetry.failures).containsExactly("IllegalStateException");
        assertThat(bad.calls).as("the failing tenant had already counted its outbox rows").contains("deleteExpiredOutbox");
        assertThat(telemetry.records).as("the rolled-back tenant's partial counts are excluded")
                .filteredOn(r -> r.startsWith("POL-OUTBOX:DISPOSED:")).containsExactly("POL-OUTBOX:DISPOSED:2");
        assertThat(store.agentCutoffs).as("the shared catalog is still disposed").hasSize(1);
    }
}
