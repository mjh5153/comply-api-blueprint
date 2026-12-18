package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PolitenessAuditorTest {
    static final Map<String, Long> TEN_SECONDS = Map.of("a.perf.invalid", 10_000L, "b.perf.invalid", 10_000L);

    private static OriginRequest at(String host, String path, long start, long total) {
        return new OriginRequest(host, path, start, total, 200);
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aCleanJournalHasNoViolations() {
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/x", 0, 100),
                at("b.perf.invalid", "/x", 50, 100),
                at("a.perf.invalid", "/y", 10_000, 100),
                at("a.perf.invalid", "/z", 20_000, 100));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).isEmpty();
        assertThat(PolitenessAuditor.firstGapShortfallMaxMs(journal, TEN_SECONDS)).isZero();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aShortFirstGapIsNoViolationButIsReportedAsTheShortfall() {
        // The limiter spaces token grants, not arrivals: the first request's connection setup shortens gap one.
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/x", 0, 10),
                at("a.perf.invalid", "/y", 9_566, 10),
                at("a.perf.invalid", "/z", 19_566, 10),
                at("b.perf.invalid", "/x", 0, 10),
                at("b.perf.invalid", "/y", 9_900, 10));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).isEmpty();
        assertThat(PolitenessAuditor.firstGapShortfallMaxMs(journal, TEN_SECONDS)).isEqualTo(434);
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aShortSecondGapIsStillAViolation() {
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/x", 0, 10),
                at("a.perf.invalid", "/y", 10_000, 10),
                at("a.perf.invalid", "/z", 13_000, 10));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS))
                .containsExactly("a.perf.invalid: gap 3000 ms < 10000 ms before /z");
        assertThat(PolitenessAuditor.firstGapShortfallMaxMs(journal, TEN_SECONDS)).isZero();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aShortGapAndAnOverlapAreBothCaught() {
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/x", 0, 12_000),
                at("a.perf.invalid", "/y", 11_000, 10),
                at("b.perf.invalid", "/x", 0, 10),
                at("b.perf.invalid", "/y", 10_000, 10),
                at("b.perf.invalid", "/z", 13_000, 10));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).hasSize(2)
                .anyMatch(v -> v.contains("a.perf.invalid") && v.contains("overlap"))
                .anyMatch(v -> v.contains("b.perf.invalid") && v.contains("gap"));
    }

    @Test
    @Tag("PERF-03")
    void PERF03_theJournalOrderDoesNotMatter() {
        // WireMock returns the journal newest-first; the audit must sort by start time itself.
        List<OriginRequest> newestFirst = List.of(
                at("b.perf.invalid", "/z", 13_000, 10),
                at("a.perf.invalid", "/y", 11_000, 10),
                at("b.perf.invalid", "/y", 9_000, 10),
                at("b.perf.invalid", "/x", 0, 10),
                at("a.perf.invalid", "/x", 0, 12_000));
        assertThat(PolitenessAuditor.violations(newestFirst, TEN_SECONDS)).hasSize(2)
                .anyMatch(v -> v.contains("a.perf.invalid") && v.contains("overlap"))
                .anyMatch(v -> v.contains("b.perf.invalid") && v.contains("gap 4000"));
        assertThat(PolitenessAuditor.firstGapShortfallMaxMs(newestFirst, TEN_SECONDS)).isEqualTo(1_000);

        List<OriginRequest> cleanNewestFirst = List.of(
                at("a.perf.invalid", "/z", 20_000, 100),
                at("a.perf.invalid", "/y", 10_000, 100),
                at("a.perf.invalid", "/x", 0, 100));
        assertThat(PolitenessAuditor.violations(cleanNewestFirst, TEN_SECONDS)).isEmpty();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aLaterGapWithinTheHundredMillisecondToleranceIsNotAViolationButOneBeyondItIs() {
        assertThat(PolitenessAuditor.TOLERANCE_MILLIS).isEqualTo(100);
        assertThat(PolitenessAuditor.violations(List.of(
                at("a.perf.invalid", "/x", 0, 10),
                at("a.perf.invalid", "/y", 10_000, 10),
                at("a.perf.invalid", "/z", 19_900, 10)), TEN_SECONDS)).isEmpty();
        assertThat(PolitenessAuditor.violations(List.of(
                at("a.perf.invalid", "/x", 0, 10),
                at("a.perf.invalid", "/y", 10_000, 10),
                at("a.perf.invalid", "/z", 19_899, 10)), TEN_SECONDS)).hasSize(1);
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aHostOutsideTheRegistryIsAViolation() {
        assertThat(PolitenessAuditor.violations(
                List.of(at("other.perf.invalid", "/x", 0, 10)), TEN_SECONDS))
                .containsExactly("other.perf.invalid: request to a host outside the generated registry");
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aRetryAfterTheFetcherHungUpOnAStubStillSleepingIsNoOverlap() {
        long read = io.github.mjh5153.comply.adapters.fetch.FetchLimits.production().read().toMillis();
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/hang", 0, 70_000),
                at("a.perf.invalid", "/hang", read + 2_000, 10));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).isEmpty();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aGenuineOverlapWithinTheReadTimeoutIsStillFlagged() {
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/hang", 0, 70_000),
                at("a.perf.invalid", "/hang", 30_000, 10));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).contains("a.perf.invalid: overlap at /hang");
    }

    @Test
    @Tag("PERF-03")
    void PERF03_anOverlapWithAnEarlierLongRequestIsCaughtNotOnlyWithTheImmediatePredecessor() {
        List<OriginRequest> journal = List.of(
                at("a.perf.invalid", "/long", 0, 30_000),
                at("a.perf.invalid", "/short", 5_000, 10),
                at("a.perf.invalid", "/late", 20_000, 10));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).contains("a.perf.invalid: overlap at /late");
    }
}
