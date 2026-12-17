package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class PolitenessAuditorTest {
    static final Map<String, Long> TEN_SECONDS = Map.of("a.perf.invalid", 10_000L, "b.perf.invalid", 10_000L);

    @Test
    @Tag("PERF-03")
    void PERF03_aCleanJournalHasNoViolations() {
        List<OriginRequest> journal = List.of(
                new OriginRequest("a.perf.invalid", "/x", 0, 100, 200),
                new OriginRequest("b.perf.invalid", "/x", 50, 100, 200),
                new OriginRequest("a.perf.invalid", "/y", 10_000, 100, 200));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).isEmpty();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aShortGapAndAnOverlapAreBothCaught() {
        List<OriginRequest> journal = List.of(
                new OriginRequest("a.perf.invalid", "/x", 0, 12_000, 200),
                new OriginRequest("a.perf.invalid", "/y", 11_000, 10, 200),
                new OriginRequest("b.perf.invalid", "/x", 0, 10, 200),
                new OriginRequest("b.perf.invalid", "/y", 3_000, 10, 200));
        assertThat(PolitenessAuditor.violations(journal, TEN_SECONDS)).hasSize(2)
                .anyMatch(v -> v.contains("a.perf.invalid") && v.contains("overlap"))
                .anyMatch(v -> v.contains("b.perf.invalid") && v.contains("gap"));
    }

    @Test
    @Tag("PERF-03")
    void PERF03_theJournalOrderDoesNotMatter() {
        // WireMock returns the journal newest-first; the audit must sort by start time itself.
        List<OriginRequest> newestFirst = List.of(
                new OriginRequest("b.perf.invalid", "/y", 3_000, 10, 200),
                new OriginRequest("a.perf.invalid", "/y", 11_000, 10, 200),
                new OriginRequest("b.perf.invalid", "/x", 0, 10, 200),
                new OriginRequest("a.perf.invalid", "/x", 0, 12_000, 200));
        assertThat(PolitenessAuditor.violations(newestFirst, TEN_SECONDS)).hasSize(2)
                .anyMatch(v -> v.contains("a.perf.invalid") && v.contains("overlap"))
                .anyMatch(v -> v.contains("b.perf.invalid") && v.contains("gap"));

        List<OriginRequest> cleanNewestFirst = List.of(
                new OriginRequest("a.perf.invalid", "/y", 10_000, 100, 200),
                new OriginRequest("a.perf.invalid", "/x", 0, 100, 200));
        assertThat(PolitenessAuditor.violations(cleanNewestFirst, TEN_SECONDS)).isEmpty();
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aGapWithinTheToleranceIsNotAViolationButOneBeyondItIs() {
        assertThat(PolitenessAuditor.violations(List.of(
                new OriginRequest("a.perf.invalid", "/x", 0, 10, 200),
                new OriginRequest("a.perf.invalid", "/y", 9_950, 10, 200)), TEN_SECONDS)).isEmpty();
        assertThat(PolitenessAuditor.violations(List.of(
                new OriginRequest("a.perf.invalid", "/x", 0, 10, 200),
                new OriginRequest("a.perf.invalid", "/y", 9_949, 10, 200)), TEN_SECONDS)).hasSize(1);
    }

    @Test
    @Tag("PERF-03")
    void PERF03_aHostOutsideTheRegistryIsAViolation() {
        assertThat(PolitenessAuditor.violations(
                List.of(new OriginRequest("other.perf.invalid", "/x", 0, 10, 200)), TEN_SECONDS))
                .containsExactly("other.perf.invalid: request to a host outside the generated registry");
    }
}
