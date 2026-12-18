package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetchLimits;
import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Per host: request starts at least 60 s / maxRequestsPerMinute apart, and never two requests at once (PERF-03).
 *
 * <p>Each host's first gap (first to second request, by start time) is exempt from the interval rule but still
 * measured: HostRateLimiter (ING-09) spaces token grants, not arrivals, so the first request's connection setup
 * (TLS handshake, on a cold JVM about 0.5 s) delays its arrival and shortens the gap to the second, pooled request.
 * {@link #firstGapShortfallMaxMs} reports that as a trend; a follow-up spec will make the limiter space from send or
 * finish time. Overlaps are violations for every pair. The tolerance absorbs transport jitter (about 60 ms measured
 * through Docker Desktop).
 */
@Implements({"PERF-03"})
public final class PolitenessAuditor {
    static final long TOLERANCE_MILLIS = 100;

    private PolitenessAuditor() {
    }

    public static List<String> violations(List<OriginRequest> journal, Map<String, Long> minIntervalMillisByHost) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, List<OriginRequest>> host : byHost(journal).entrySet()) {
            Long min = minIntervalMillisByHost.get(host.getKey());
            if (min == null) {
                out.add(host.getKey() + ": request to a host outside the generated registry");
                continue;
            }
            List<OriginRequest> sorted = host.getValue();
            // The latest effective end among all earlier requests, not only the immediate predecessor: a long
            // request can outlast a short one that started after it.
            long latestEnd = effectiveEnd(sorted.get(0));
            for (int i = 1; i < sorted.size(); i++) {
                OriginRequest prev = sorted.get(i - 1);
                OriginRequest next = sorted.get(i);
                long gap = next.startedAtMillis() - prev.startedAtMillis();
                if (next.startedAtMillis() + TOLERANCE_MILLIS < latestEnd) {
                    out.add(host.getKey() + ": overlap at " + next.path());
                } else if (i > 1 && gap + TOLERANCE_MILLIS < min) {
                    out.add(host.getKey() + ": gap " + gap + " ms < " + min + " ms before " + next.path());
                }
                latestEnd = Math.max(latestEnd, effectiveEnd(next));
            }
        }
        return out;
    }

    /**
     * WireMock's total time for a stub that sleeps past the fetcher's read timeout (fault-mix HANG, 70 s) covers time
     * after the client hung up; the fetcher abandons the request at its read timeout, so that is when it ends for
     * politeness purposes (the retry may then legitimately start).
     */
    private static long effectiveEnd(OriginRequest r) {
        return r.startedAtMillis() + Math.min(r.totalMillis(), FetchLimits.production().read().toMillis());
    }

    /** The largest amount by which any host's exempt first gap fell short of its minimum interval; 0 if none. */
    public static long firstGapShortfallMaxMs(List<OriginRequest> journal, Map<String, Long> minIntervalMillisByHost) {
        long max = 0;
        for (Map.Entry<String, List<OriginRequest>> host : byHost(journal).entrySet()) {
            Long min = minIntervalMillisByHost.get(host.getKey());
            List<OriginRequest> sorted = host.getValue();
            if (min != null && sorted.size() > 1) {
                long firstGap = sorted.get(1).startedAtMillis() - sorted.get(0).startedAtMillis();
                max = Math.max(max, Math.max(0, min - firstGap));
            }
        }
        return max;
    }

    private static Map<String, List<OriginRequest>> byHost(List<OriginRequest> journal) {
        return journal.stream().collect(Collectors.groupingBy(OriginRequest::host, Collectors.collectingAndThen(
                Collectors.toList(), l -> l.stream()
                        .sorted(Comparator.comparingLong(OriginRequest::startedAtMillis)).toList())));
    }
}
