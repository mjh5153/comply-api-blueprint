package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.MappingBuilder;
import com.github.tomakehurst.wiremock.http.ResponseDefinition;
import com.github.tomakehurst.wiremock.stubbing.StubMapping;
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

    // Five single-source OSCAL hosts, all changed: src-000 SLOW, 001 RATE_LIMITED, 002 SERVER_ERROR, 003 HANG,
    // 004 OFF_ALLOW_REDIRECT.
    static final Scenario EACH_FAULT = new Scenario("each-fault", 5, 0.0, 1, 6, 1.0, false,
            new Scenario.Faults(0.2, 0.2, 0.2, 0.2, 1), null, null, List.of(), 900, null, true);

    private static List<StubMapping> mappingsFor(OriginPlan plan, OriginPlan.Epoch epoch, SyntheticSource s) {
        return plan.stubs(epoch).stream().map(MappingBuilder::build)
                .filter(m -> m.getRequest().getHost().getExpected().equals(s.host())).toList();
    }

    private static ResponseDefinition only(OriginPlan plan, OriginPlan.Epoch epoch, SyntheticSource s) {
        List<StubMapping> found = mappingsFor(plan, epoch, s);
        assertThat(found).hasSize(1);
        return found.get(0).getResponse();
    }

    private static String etag(ResponseDefinition r) {
        return r.getHeaders().getHeader("ETag").firstValue();
    }

    @Test
    @Tag("PERF-04")
    void PERF04_unchangedOscalAnswers304WithThePrimedEtagAndChangedOscalAnswers200WithANewEtag() {
        Scenario warm = new Scenario("warm-four", 4, 0.0, 1, 6, 0.5, false, null, null, null, List.of(), 900,
                null, true);
        List<SyntheticSource> sources = RegistryGenerator.sources(warm, "p");
        OriginPlan plan = OriginPlan.of(warm, sources);

        ResponseDefinition changedPrime = only(plan, OriginPlan.Epoch.PRIME, sources.get(0));
        ResponseDefinition changedTimed = only(plan, OriginPlan.Epoch.TIMED, sources.get(0));
        assertThat(changedPrime.getStatus()).isEqualTo(200);
        assertThat(changedTimed.getStatus()).isEqualTo(200);
        assertThat(etag(changedTimed)).isNotEqualTo(etag(changedPrime));
        assertThat(changedTimed.getByteBody()).isNotEqualTo(changedPrime.getByteBody());

        ResponseDefinition unchangedPrime = only(plan, OriginPlan.Epoch.PRIME, sources.get(3));
        ResponseDefinition unchangedTimed = only(plan, OriginPlan.Epoch.TIMED, sources.get(3));
        assertThat(unchangedTimed.getStatus()).isEqualTo(304);
        assertThat(etag(unchangedTimed)).isEqualTo(etag(unchangedPrime));
    }

    @Test
    @Tag("PERF-04")
    void PERF04_primeStubsCarryNoFaultsEvenForFaultedHosts() {
        List<SyntheticSource> sources = RegistryGenerator.sources(EACH_FAULT, "p");
        OriginPlan plan = OriginPlan.of(EACH_FAULT, sources);
        for (SyntheticSource s : sources) {
            assertThat(plan.fault(s)).isNotEqualTo(Fault.NONE);
            ResponseDefinition r = only(plan, OriginPlan.Epoch.PRIME, s);
            assertThat(r.getStatus()).as(s.host()).isEqualTo(200);
            assertThat(r.getFixedDelayMilliseconds()).as(s.host()).isNull();
            assertThat(r.getHeaders().getHeader("Retry-After").isPresent()).isFalse();
            assertThat(r.getHeaders().getHeader("Location").isPresent()).isFalse();
        }
    }

    @Test
    @Tag("PERF-04")
    void PERF04_eachFaultAnswersItsExactResponseInTheTimedRun() {
        List<SyntheticSource> sources = RegistryGenerator.sources(EACH_FAULT, "p");
        OriginPlan plan = OriginPlan.of(EACH_FAULT, sources);
        assertThat(sources.stream().map(plan::fault)).containsExactly(Fault.SLOW, Fault.RATE_LIMITED,
                Fault.SERVER_ERROR, Fault.HANG, Fault.OFF_ALLOW_REDIRECT);

        ResponseDefinition slow = only(plan, OriginPlan.Epoch.TIMED, sources.get(0));
        assertThat(slow.getStatus()).isEqualTo(200);
        assertThat(slow.getFixedDelayMilliseconds()).isEqualTo(8_000);

        ResponseDefinition limited = only(plan, OriginPlan.Epoch.TIMED, sources.get(1));
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeaders().getHeader("Retry-After").firstValue()).isEqualTo("2");

        assertThat(only(plan, OriginPlan.Epoch.TIMED, sources.get(2)).getStatus()).isEqualTo(503);

        ResponseDefinition hang = only(plan, OriginPlan.Epoch.TIMED, sources.get(3));
        assertThat(hang.getStatus()).isEqualTo(200);
        assertThat(hang.getFixedDelayMilliseconds()).isEqualTo(70_000);

        ResponseDefinition redirect = only(plan, OriginPlan.Epoch.TIMED, sources.get(4));
        assertThat(redirect.getStatus()).isEqualTo(302);
        assertThat(redirect.getHeaders().getHeader("Location").firstValue()).contains("outside.perf.invalid");
    }

    @Test
    @Tag("PERF-04")
    void PERF04_bigAndOversizeBodiesReachTheirConfiguredSizes() {
        Scenario big = new Scenario("big-two", 2, 0.0, 1, 6, 0.05, true, null, 45, 60, List.of(), 2700, null, true);
        List<SyntheticSource> sources = RegistryGenerator.sources(big, "p");
        OriginPlan plan = OriginPlan.of(big, sources);
        assertThat(plan.fault(sources.get(0))).isEqualTo(Fault.BIG);
        assertThat(plan.fault(sources.get(1))).isEqualTo(Fault.OVERSIZE);

        ResponseDefinition bigResponse = only(plan, OriginPlan.Epoch.TIMED, sources.get(0));
        ResponseDefinition oversize = only(plan, OriginPlan.Epoch.TIMED, sources.get(1));
        assertThat(bigResponse.getStatus()).isEqualTo(200);
        assertThat(bigResponse.getByteBody().length).isGreaterThanOrEqualTo(45 * 1024 * 1024);
        assertThat(oversize.getStatus()).isEqualTo(200);
        assertThat(oversize.getByteBody().length).isGreaterThanOrEqualTo(60 * 1024 * 1024);
        // Priming stays small: the cap must be hit in the timed run only.
        assertThat(only(plan, OriginPlan.Epoch.PRIME, sources.get(0)).getByteBody().length)
                .isLessThan(1024 * 1024);
    }

    @Test
    @Tag("PERF-04")
    void PERF04_changedEcfrSourcesUseTheChangedDateAndUnchangedOnesTheOriginalDate() {
        Scenario ecfr = new Scenario("ecfr-two", 2, 1.0, 1, 6, 0.5, false, null, null, null, List.of(), 900,
                null, true);
        List<SyntheticSource> sources = RegistryGenerator.sources(ecfr, "p");
        OriginPlan plan = OriginPlan.of(ecfr, sources);

        assertThat(dates(plan, OriginPlan.Epoch.TIMED, sources.get(0))).containsExactly(true, true, true);
        assertThat(datesIn(plan, sources.get(0), OriginPlan.CHANGED_DATE)).isTrue();
        assertThat(datesIn(plan, sources.get(0), OriginPlan.PRIME_DATE)).isFalse();
        assertThat(datesIn(plan, sources.get(1), OriginPlan.PRIME_DATE)).isTrue();
        assertThat(datesIn(plan, sources.get(1), OriginPlan.CHANGED_DATE)).isFalse();
    }

    /** One entry per part: the versions body and the content URL of the changed source both carry the date. */
    private static List<Boolean> dates(OriginPlan plan, OriginPlan.Epoch epoch, SyntheticSource s) {
        List<StubMapping> found = mappingsFor(plan, epoch, s);
        return OriginPlan.PARTS.stream().map(part -> {
            boolean versions = found.stream().anyMatch(m -> m.getRequest().getUrlMatcher().getExpected()
                    .equals(OriginPlan.VERSIONS_PATH)
                    && m.getResponse().getBody().contains(OriginPlan.CHANGED_DATE));
            boolean content = found.stream().anyMatch(m -> m.getRequest().getUrlMatcher().getExpected()
                    .equals("/api/versioner/v1/full/" + OriginPlan.CHANGED_DATE + "/title-45.xml")
                    && m.getRequest().getQueryParameters().get("part").getExpected().equals(part));
            return versions && content;
        }).toList();
    }

    /** True when every versions body and every content URL of the source uses exactly this date. */
    private static boolean datesIn(OriginPlan plan, SyntheticSource s, String date) {
        List<StubMapping> found = mappingsFor(plan, OriginPlan.Epoch.TIMED, s);
        boolean versions = found.stream()
                .filter(m -> m.getRequest().getUrlMatcher().getExpected().equals(OriginPlan.VERSIONS_PATH))
                .allMatch(m -> m.getResponse().getBody().contains("\"latest_amendment_date\": \"" + date + "\""));
        boolean content = found.stream()
                .filter(m -> !m.getRequest().getUrlMatcher().getExpected().equals(OriginPlan.VERSIONS_PATH))
                .allMatch(m -> m.getRequest().getUrlMatcher().getExpected().contains("/full/" + date + "/"));
        return versions && content;
    }
}
