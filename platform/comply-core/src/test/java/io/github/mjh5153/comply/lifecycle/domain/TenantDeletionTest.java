package io.github.mjh5153.comply.lifecycle.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The deletion record: steps one at a time, PURGED after the last data step, COMPLETE only once backups expire. */
@Implements({"DATA-15", "DATA-26"})
class TenantDeletionTest {
    private static final Instant T0 = Instant.parse("2026-11-29T00:00:00Z");

    @Test
    @Tag("DATA-26")
    void DATA26_completeOnlyAfterBackupsExpire() {
        TenantDeletion d = TenantDeletion.requested(T0, "op-1");
        for (DisposalStep step : DisposalStep.values()) {
            if (step != DisposalStep.BACKUPS) {
                d = d.record(new StepRecord(step, StepOutcome.DONE, 0, ""));
            }
        }
        d = d.purged(T0.plusSeconds(60), Optional.of(Duration.ofDays(35)));
        assertEquals(DeletionState.PURGED, d.state());
        assertEquals(Optional.of(T0.plusSeconds(60).plus(Duration.ofDays(35))), d.backupsExpireAt());
        assertEquals(DeletionState.PURGED, d.completeIfBackupsExpired(T0.plus(Duration.ofDays(35))).state());
        assertEquals(DeletionState.COMPLETE, d.completeIfBackupsExpired(T0.plus(Duration.ofDays(36))).state());
    }

    @Test
    @Tag("DATA-26")
    void DATA26_unknownBackupRetentionStaysPurged() {
        TenantDeletion d = TenantDeletion.requested(T0, "op-1").purged(T0, Optional.empty());
        assertEquals(DeletionState.PURGED, d.completeIfBackupsExpired(T0.plus(Duration.ofDays(3650))).state());
        assertEquals(StepOutcome.RETAINED, d.step(DisposalStep.BACKUPS).orElseThrow().outcome());
    }

    @Test
    @Tag("DATA-15")
    void DATA15_nextStepResumesAfterTheLastRecordedStep() {
        TenantDeletion d = TenantDeletion.requested(T0, "op-1")
                .record(new StepRecord(DisposalStep.RESULTS, StepOutcome.DONE, 3, ""));
        assertEquals(Optional.of(DisposalStep.EXPLANATIONS), d.nextStep());
    }
}
