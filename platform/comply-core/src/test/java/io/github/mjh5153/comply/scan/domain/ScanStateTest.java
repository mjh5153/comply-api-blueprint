package io.github.mjh5153.comply.scan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"SCAN-15", "SCAN-17"})
class ScanStateTest {
    private static final TenantId TENANT = TenantId.of("00000000-0000-0000-0000-0000000000a1");
    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");
    private static final Instant T1 = T0.plusSeconds(5);
    private static final CatalogVersionId CATALOG = CatalogVersionId.of("catalog_2026_11_28_1");
    private static final ContentHash HASH = ContentHash.of("x".getBytes(StandardCharsets.UTF_8));

    private static final List<ScanState> WORKING = List.of(ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE,
            ScanState.EXPLAINING, ScanState.PERSISTING);
    private static final Set<ScanState> TERMINAL = EnumSet.of(ScanState.COMPLETED, ScanState.CANCELLED,
            ScanState.FAILED_PERMANENT, ScanState.EXPIRED);

    /** The 11 forward moves of umbrella 6.3 with decisions 11, 17 and 21, written out. */
    private static final List<ScanState[]> FORWARD = List.of(
            new ScanState[] {ScanState.ACCEPTED, ScanState.QUEUED},
            new ScanState[] {ScanState.ACCEPTED, ScanState.EXPIRED},
            new ScanState[] {ScanState.QUEUED, ScanState.EVALUATING},
            new ScanState[] {ScanState.QUEUED, ScanState.EXPIRED},
            new ScanState[] {ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE},
            new ScanState[] {ScanState.RETRIEVING_EVIDENCE, ScanState.EXPLAINING},
            new ScanState[] {ScanState.RETRIEVING_EVIDENCE, ScanState.PERSISTING},
            new ScanState[] {ScanState.EXPLAINING, ScanState.PERSISTING},
            new ScanState[] {ScanState.PERSISTING, ScanState.COMPLETED},
            new ScanState[] {ScanState.CANCEL_REQUESTED, ScanState.CANCELLED},
            new ScanState[] {ScanState.FAILED_RETRYABLE, ScanState.EXPIRED});

    private static boolean expected(ScanState from, ScanState to, ScanState resume) {
        if (TERMINAL.contains(from)) {
            return false;
        }
        if (from == to) {
            return WORKING.contains(from);
        }
        for (ScanState[] pair : FORWARD) {
            if (pair[0] == from && pair[1] == to) {
                return true;
            }
        }
        boolean failOrCancel = to == ScanState.FAILED_RETRYABLE || to == ScanState.FAILED_PERMANENT
                || to == ScanState.CANCEL_REQUESTED;
        if (failOrCancel && from != ScanState.CANCEL_REQUESTED) {
            return true;
        }
        return from == ScanState.FAILED_RETRYABLE && resume != null && to == resume;
    }

    private static Scan scanIn(ScanState status, ScanState resume) {
        return new Scan(TENANT, UUID.fromString("00000000-0000-0000-0000-000000000001"), status, 4, resume,
                UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, null, null), HASH,
                HASH, T0, T0, status == ScanState.COMPLETED ? T0 : null, null);
    }

    @Test
    @Tag("SCAN-15")
    @Tag("SCAN-17")
    void SCAN15_SCAN17_everyLegalMoveIsAllowedAndEveryOtherThrows() {
        assertThat(FORWARD).hasSize(11);
        List<ScanState> resumes = new ArrayList<>();
        resumes.add(null);
        resumes.addAll(WORKING);
        for (ScanState from : ScanState.values()) {
            for (ScanState to : ScanState.values()) {
                for (ScanState resume : resumes) {
                    assertThat(ScanState.allowed(from, to, resume))
                            .as("%s -> %s (resume %s)", from, to, resume)
                            .isEqualTo(expected(from, to, resume));
                }
            }
        }
        int allowedCount = 0;
        for (ScanState from : ScanState.values()) {
            List<ScanState> scanResumes = from == ScanState.FAILED_RETRYABLE
                    ? WORKING : Collections.singletonList(null);
            for (ScanState resume : scanResumes) {
                Scan scan = scanIn(from, resume);
                for (ScanState to : ScanState.values()) {
                    if (expected(from, to, resume)) {
                        Scan next = scan.moveTo(to, T1);
                        allowedCount++;
                        assertThat(next.status()).isEqualTo(to);
                        assertThat(next.version()).isEqualTo(scan.version() + 1);
                        assertThat(next.statusChangedAt()).isEqualTo(T1);
                        assertThat(next.completedAt()).isEqualTo(to == ScanState.COMPLETED ? T1 : null);
                        assertThat(next.resumeStatus()).isEqualTo(to == ScanState.FAILED_RETRYABLE ? from : null);
                    } else {
                        assertThatThrownBy(() -> scan.moveTo(to, T1)).as("%s -> %s", from, to)
                                .isInstanceOf(IllegalStateException.class);
                    }
                }
            }
        }
        assertThat(allowedCount).isGreaterThan(FORWARD.size());
        for (ScanState terminal : TERMINAL) {
            assertThat(terminal.terminal()).isTrue();
            assertThat(terminal.active()).isFalse();
            for (ScanState to : ScanState.values()) {
                assertThat(ScanState.allowed(terminal, to, null)).isFalse();
            }
        }
        for (ScanState s : ScanState.values()) {
            assertThat(s.working()).isEqualTo(WORKING.contains(s));
            assertThat(s.active()).isEqualTo(!TERMINAL.contains(s));
        }
    }

    @Test
    @Tag("SCAN-15")
    @Tag("SCAN-17")
    void SCAN15_SCAN17_aRetryableFailureRemembersTheStageAndResumingClearsIt() {
        Scan evaluating = scanIn(ScanState.EVALUATING, null);
        Scan failed = evaluating.failRetryable("DB_UNAVAILABLE", T1);
        assertThat(failed.status()).isEqualTo(ScanState.FAILED_RETRYABLE);
        assertThat(failed.resumeStatus()).isEqualTo(ScanState.EVALUATING);
        assertThat(failed.failureCode()).isEqualTo("DB_UNAVAILABLE");
        assertThat(failed.version()).isEqualTo(evaluating.version() + 1);

        Scan resumed = failed.moveTo(ScanState.EVALUATING, T1.plusSeconds(1));
        assertThat(resumed.status()).isEqualTo(ScanState.EVALUATING);
        assertThat(resumed.resumeStatus()).isNull();
        assertThatThrownBy(() -> failed.moveTo(ScanState.PERSISTING, T1)).isInstanceOf(IllegalStateException.class);

        Scan permanent = evaluating.failPermanent("SCAN_RULE_INVALID", T1);
        assertThat(permanent.status()).isEqualTo(ScanState.FAILED_PERMANENT);
        assertThat(permanent.resumeStatus()).isNull();
        assertThat(permanent.completedAt()).isNull();

        Scan renewed = evaluating.takeOver(T1);
        assertThat(renewed.status()).isEqualTo(ScanState.EVALUATING);
        assertThat(renewed.version()).isEqualTo(evaluating.version() + 1);
        assertThat(renewed.statusChangedAt()).isEqualTo(T1);
        Scan queued = scanIn(ScanState.QUEUED, null);
        assertThatThrownBy(() -> queued.takeOver(T1)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Tag("SCAN-15")
    void SCAN15_leaseAndExpiryOnlyApplyToScansNoWorkerHolds() {
        Scan queued = scanIn(ScanState.QUEUED, null);
        Duration hour = Duration.ofHours(1);
        assertThat(queued.expiredAt(T0.plus(hour).minusSeconds(1), hour)).isFalse();
        assertThat(queued.expiredAt(T0.plus(hour), hour)).isTrue();
        assertThat(scanIn(ScanState.ACCEPTED, null).expiredAt(T0.plus(hour), hour)).isTrue();
        assertThat(scanIn(ScanState.FAILED_RETRYABLE, ScanState.EVALUATING).expiredAt(T0.plus(hour), hour)).isTrue();
        assertThat(scanIn(ScanState.EVALUATING, null).expiredAt(T0.plus(hour), hour)).isFalse();
        assertThat(scanIn(ScanState.COMPLETED, null).expiredAt(T0.plus(hour), hour)).isFalse();

        Duration lease = Duration.ofMinutes(5);
        assertThat(queued.leaseExpired(T0.plus(lease).minusSeconds(1), lease)).isFalse();
        assertThat(queued.leaseExpired(T0.plus(lease), lease)).isTrue();
    }

    @Test
    @Tag("SCAN-15")
    void SCAN15_aWorkingScanIsAbandonedOnlyPastBothTheExpiryAndTheLeaseAndACancelIsStaleOnlyPastTheLease() {
        Duration hour = Duration.ofHours(1);
        Duration lease = Duration.ofMinutes(5);
        Scan evaluating = scanIn(ScanState.EVALUATING, null);
        assertThat(evaluating.abandonedAt(T0.plus(hour).minusSeconds(1), hour, lease)).isFalse();
        assertThat(evaluating.abandonedAt(T0.plus(hour), hour, lease)).isTrue();
        for (ScanState working : WORKING) {
            assertThat(scanIn(working, null).abandonedAt(T0.plus(hour), hour, lease)).as(working.name()).isTrue();
        }
        // A renewed lease keeps the scan its worker's, however old the scan is.
        Scan renewed = evaluating.takeOver(T0.plus(hour).minus(lease).plusSeconds(1));
        assertThat(renewed.abandonedAt(T0.plus(hour), hour, lease)).isFalse();
        assertThat(renewed.abandonedAt(T0.plus(hour).plusSeconds(1), hour, lease)).isTrue();
        for (ScanState other : ScanState.values()) {
            if (!WORKING.contains(other)) {
                ScanState resume = other == ScanState.FAILED_RETRYABLE ? ScanState.EVALUATING : null;
                assertThat(scanIn(other, resume).abandonedAt(T0.plus(hour), hour, lease)).as(other.name()).isFalse();
            }
        }

        Scan cancelling = scanIn(ScanState.CANCEL_REQUESTED, null);
        assertThat(cancelling.staleCancelAt(T0.plus(lease).minusSeconds(1), lease)).isFalse();
        assertThat(cancelling.staleCancelAt(T0.plus(lease), lease)).isTrue();
        assertThat(evaluating.staleCancelAt(T0.plus(hour), lease)).isFalse();
        assertThat(scanIn(ScanState.CANCELLED, null).staleCancelAt(T0.plus(hour), lease)).isFalse();
    }
}
