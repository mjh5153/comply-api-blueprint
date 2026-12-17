package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class OriginPlanTest {
    static final Scenario FAULTS = new Scenario("fault-mix", 50, 0.4, 2, 6, 0.05, false,
            new Scenario.Faults(0.10, 0.05, 0.05, 0.02, 1), null, null, List.of(), 900, null, true);

    @Test
    @Tag("PERF-04")
    void PERF04_faultsAreAssignedPerHostDeterministicallyAndRoundedUp() {
        List<SyntheticSource> sources = RegistryGenerator.sources(FAULTS, "p");
        OriginPlan plan = OriginPlan.of(FAULTS, sources);

        Map<Fault, Long> hostsByFault = sources.stream().collect(java.util.stream.Collectors.groupingBy(
                plan::fault, java.util.stream.Collectors.mapping(SyntheticSource::host,
                        java.util.stream.Collectors.collectingAndThen(java.util.stream.Collectors.toSet(),
                                s -> (long) s.size()))));
        // 25 hosts: ceil(2.5)=3 slow, ceil(1.25)=2 rate-limited, 2 server-error, ceil(0.5)=1 hang, 1 redirect.
        assertThat(hostsByFault).containsEntry(Fault.SLOW, 3L).containsEntry(Fault.RATE_LIMITED, 2L)
                .containsEntry(Fault.SERVER_ERROR, 2L).containsEntry(Fault.HANG, 1L)
                .containsEntry(Fault.OFF_ALLOW_REDIRECT, 1L).containsEntry(Fault.NONE, 16L);
        assertThat(OriginPlan.of(FAULTS, sources).fault(sources.get(7))).isEqualTo(plan.fault(sources.get(7)));
    }

    @Test
    @Tag("PERF-03")
    void PERF03_minimumIntervalPerHostFollowsTheRegistryRate() {
        List<SyntheticSource> sources = RegistryGenerator.sources(FAULTS, "p");
        assertThat(OriginPlan.of(FAULTS, sources).minIntervalMillisByHost(6))
                .hasSize(25).containsEntry("src-000.perf.invalid", 10_000L);
    }

    @Test
    @Tag("PERF-04")
    void PERF04_warmRunsChangeOnlyTheChangedShareAndColdRunsChangeEverything() {
        List<SyntheticSource> sources = RegistryGenerator.sources(FAULTS, "p");
        assertThat(sources.stream().filter(OriginPlan.of(FAULTS, sources)::changed)).hasSize(3);
        Scenario cold = new Scenario("load-cold-1x", 50, 0.4, 2, 6, 0.05, true, null, null, null, List.of(), 900,
                null, true);
        assertThat(OriginPlan.of(cold, sources).stubs(OriginPlan.Epoch.TIMED)).isNotEmpty();
        assertThat(sources.stream().filter(OriginPlan.of(cold, sources)::changed)).hasSize(50);
    }
}
