package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CATALOG;
import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static io.github.mjh5153.comply.scan.application.ScanFakes.NOW;
import static io.github.mjh5153.comply.scan.application.ScanFakes.RULESET;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Lazy expiry on the status read: which scans a read finishes, and which it leaves for their worker. */
@Implements({"SCAN-04", "SCAN-15"})
class ScanReadsTest {
    private static final Duration LEASE = Duration.ofMinutes(5);

    private final ScanFakes.InMemoryScanRepository rows = new ScanFakes.InMemoryScanRepository();
    private final List<Scan> written = new ArrayList<>();
    private final ScanReads reads = new ScanReads(new Recording(rows, written), new ScanFakes.InMemoryResultRepository(),
            ScanFakes.settings(Set.of()), CLOCK);

    /** A scan walked to {@code state}; the last move happens at {@code changedAt}. */
    private Scan scanIn(ScanState state, Instant acceptedAt, Instant changedAt) {
        Scan scan = Scan.accepted(TENANT_A, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CATALOG, RULESET, "engine/1", null, null, null), ScanFakes.hash("fingerprint"),
                ScanOptions.none().hash(), acceptedAt);
        List<ScanState> path = switch (state) {
            case EVALUATING -> List.of(ScanState.QUEUED, ScanState.EVALUATING);
            case CANCEL_REQUESTED -> List.of(ScanState.QUEUED, ScanState.CANCEL_REQUESTED);
            default -> throw new IllegalArgumentException("not needed here");
        };
        for (int i = 0; i < path.size(); i++) {
            scan = scan.moveTo(path.get(i), i == path.size() - 1 ? changedAt : acceptedAt);
        }
        rows.rows.put(scan.scanId(), scan);
        return scan;
    }

    @Test
    @Tag("SCAN-04")
    @Tag("SCAN-15")
    void SCAN04_SCAN15_aWorkingScanPastBothTheExpiryAndTheLeaseExpiresThroughFailedRetryableOnRead() {
        Scan stale = scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)), NOW.minus(LEASE).minusSeconds(1));

        Scan read = reads.status(stale.scanId());

        assertThat(read.status()).isEqualTo(ScanState.EXPIRED);
        assertThat(read.resumeStatus()).isNull();
        assertThat(written).extracting(Scan::status).containsExactly(ScanState.FAILED_RETRYABLE, ScanState.EXPIRED);
        assertThat(written.get(0).resumeStatus()).as("the first write remembers where the scan was")
                .isEqualTo(ScanState.EVALUATING);
        assertThat(written).extracting(Scan::version).containsExactly(stale.version() + 1, stale.version() + 2);
        assertThat(rows.rows.get(stale.scanId()).status()).isEqualTo(ScanState.EXPIRED);
    }

    @Test
    @Tag("SCAN-04")
    @Tag("SCAN-15")
    void SCAN04_SCAN15_aWorkingScanInsideTheLeaseOrInsideTheExpiryIsLeftToItsWorkerOnRead() {
        Scan leased = scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)), NOW.minus(LEASE).plusSeconds(30));
        assertThat(reads.status(leased.scanId())).isEqualTo(leased);

        Scan young = scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofMinutes(10)), NOW.minus(LEASE).minusSeconds(1));
        assertThat(reads.status(young.scanId())).isEqualTo(young);

        assertThat(written).isEmpty();
    }

    @Test
    @Tag("SCAN-04")
    @Tag("SCAN-15")
    void SCAN04_SCAN15_aCancelRequestedScanPastTheLeaseIsCancelledOnRead() {
        Scan stale = scanIn(ScanState.CANCEL_REQUESTED, NOW.minus(Duration.ofMinutes(20)),
                NOW.minus(LEASE).minusSeconds(1));

        Scan read = reads.status(stale.scanId());

        assertThat(read.status()).isEqualTo(ScanState.CANCELLED);
        assertThat(written).extracting(Scan::status).containsExactly(ScanState.CANCELLED);
    }

    @Test
    @Tag("SCAN-04")
    @Tag("SCAN-15")
    void SCAN04_SCAN15_aCancelRequestedScanInsideTheLeaseIsUntouchedOnRead() {
        Scan fresh = scanIn(ScanState.CANCEL_REQUESTED, NOW.minus(Duration.ofMinutes(20)),
                NOW.minus(LEASE).plusSeconds(30));

        assertThat(reads.status(fresh.scanId())).isEqualTo(fresh);
        assertThat(written).isEmpty();
    }

    /** Remembers every scan written through it. */
    private static final class Recording implements ScanRepository {
        private final ScanRepository delegate;
        private final List<Scan> written;

        Recording(ScanRepository delegate, List<Scan> written) {
            this.delegate = delegate;
            this.written = written;
        }

        @Override
        public AcceptOutcome accept(AcceptCommand command) {
            return delegate.accept(command);
        }

        @Override
        public Optional<Scan> find(UUID scanId) {
            return delegate.find(scanId);
        }

        @Override
        public boolean update(Scan next, long expectedVersion) {
            boolean ok = delegate.update(next, expectedVersion);
            if (ok) {
                written.add(next);
            }
            return ok;
        }

        @Override
        public void insertOutbox(OutboxEvent event) {
            delegate.insertOutbox(event);
        }
    }
}
