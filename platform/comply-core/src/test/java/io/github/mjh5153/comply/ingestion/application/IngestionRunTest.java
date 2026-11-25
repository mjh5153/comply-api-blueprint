package io.github.mjh5153.comply.ingestion.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.ingestion.domain.CheckReport;
import io.github.mjh5153.comply.ingestion.domain.LockKey;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"ING-04", "ING-05", "DEC-ACK"})
class IngestionRunTest {
    static final LocalDate DAY = LocalDate.of(2026, 11, 22);
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-22T08:00:00Z"), ZoneOffset.UTC);

    final FakeFetcher fetcher = new FakeFetcher()
            .ok(Sources.NIST_URI, "{\"catalog\":{}}", "text/plain", "\"n1\"")
            .ok(Sources.VERSIONS_164, "2026-10-01", "application/json", null)
            .ok(Sources.full164("2026-10-01"), "<part/>", "application/xml", null);
    final InMemorySourceChecks checks = new InMemorySourceChecks();
    final FakeLock lock = new FakeLock();
    final List<CheckReport> telemetry = new ArrayList<>();
    final IngestionRun run = new IngestionRun(SourceRegistry.of(List.of(Sources.nist(), Sources.ecfr())),
            new CheckSource(fetcher, new FakeStore(), checks, new FakeMetadata(), CLOCK, Sources.REGISTRY), checks,
            lock, (source, report) -> telemetry.add(report));

    @Test
    @Tag("ING-04")
    void ING04_onlyDueRequestsAreCheckedAndASecondRunTheSameDayDoesNothing() {
        IngestionRun.Result first = run.run(DAY);
        assertThat(first.reports()).hasSize(2);
        assertThat(first.allRecorded()).isTrue();
        assertThat(telemetry).hasSize(2);
        int requests = fetcher.requests.size();

        IngestionRun.Result second = run.run(DAY);

        assertThat(second.reports()).isEmpty();
        assertThat(second.allRecorded()).isTrue();
        assertThat(fetcher.requests).hasSize(requests);
        assertThat(lock.held).as("every lock released").isEmpty();
    }

    @Test
    @Tag("ING-05")
    void ING05_aSourceLockedByAnotherRunIsSkippedAndNothingIsRecordedForIt() {
        lock.heldElsewhere.add(LockKey.of(Sources.ecfr().sourceId(), DAY));

        IngestionRun.Result result = run.run(DAY);

        assertThat(result.lockedElsewhere()).containsExactly(Sources.ecfr().sourceId());
        assertThat(result.reports()).extracting(r -> r.check().sourceId()).containsExactly(Sources.nist().sourceId());
        assertThat(result.allRecorded()).as("the other run owns that source").isTrue();
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_aSourceWhoseOutcomeCannotBeRecordedFailsTheRunButOtherSourcesStillRun() {
        checks.failRecordsFor = Sources.ecfr().sourceId();

        IngestionRun.Result result = run.run(DAY);

        assertThat(result.allRecorded()).isFalse();
        assertThat(result.unrecorded()).containsExactly("ecfr-title45-hipaa/part-164");
        assertThat(result.reports()).extracting(r -> r.check().sourceId()).containsExactly(Sources.nist().sourceId());
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_aRuntimeExceptionForOneRequestIsRecordedFailedAndTheSourcesLaterRequestsStillRun() {
        FakeFetcher partly = new FakeFetcher()
                .throwsRuntime(Sources.VERSIONS_162, new IllegalStateException("boom"))
                .ok(Sources.VERSIONS_164, "2026-10-01", "application/json", null)
                .ok(Sources.full164("2026-10-01"), "<part/>", "application/xml", null);
        IngestionRun partlyRun = new IngestionRun(SourceRegistry.of(List.of(Sources.ecfrTwoParts())),
                new CheckSource(partly, new FakeStore(), checks, new FakeMetadata(), CLOCK, Sources.REGISTRY),
                checks, lock, (source, report) -> telemetry.add(report));

        IngestionRun.Result result = partlyRun.run(DAY);

        assertThat(result.allRecorded()).isTrue();
        assertThat(result.reports()).extracting(r -> r.check().requestKey() + ":" + r.check().outcome())
                .containsExactly("part-162:FAILED", "part-164:CHANGED_STORED");
        assertThat(telemetry).hasSize(2);
        assertThat(lock.held).as("the lock is released").isEmpty();
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_aTelemetryFailureNeverMarksARecordedCheckUnrecorded() {
        IngestionRun brokenMeters = new IngestionRun(SourceRegistry.of(List.of(Sources.nist(), Sources.ecfr())),
                new CheckSource(fetcher, new FakeStore(), checks, new FakeMetadata(), CLOCK, Sources.REGISTRY),
                checks, lock, (source, report) -> {
                    throw new IllegalStateException("meter registry broken");
                });

        IngestionRun.Result result = brokenMeters.run(DAY);

        assertThat(result.allRecorded()).isTrue();
        assertThat(result.reports()).hasSize(2);
        assertThat(lock.held).isEmpty();
    }

    @Test
    @Tag("DEC-ACK")
    void DECACK_anUnrecordedCheckNamesTheExceptionClassOnly() {
        checks.failRecordsFor = Sources.ecfr().sourceId();

        IngestionRun.Result result = run.run(DAY);

        assertThat(result.failures()).containsExactly(
                new IngestionRun.Unrecorded("ecfr-title45-hipaa/part-164", "IllegalStateException"));
    }
}
