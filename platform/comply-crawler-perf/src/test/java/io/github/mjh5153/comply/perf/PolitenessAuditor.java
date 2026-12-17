package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.perf.PerfOrigin.OriginRequest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Per host: request starts at least 60 s / maxRequestsPerMinute apart, and never two requests at once (PERF-03). */
public final class PolitenessAuditor {
    static final long TOLERANCE_MILLIS = 50;

    private PolitenessAuditor() {
    }

    public static List<String> violations(List<OriginRequest> journal, Map<String, Long> minIntervalMillisByHost) {
        List<String> out = new ArrayList<>();
        Map<String, List<OriginRequest>> byHost = journal.stream()
                .collect(Collectors.groupingBy(OriginRequest::host));
        for (Map.Entry<String, List<OriginRequest>> host : byHost.entrySet()) {
            Long min = minIntervalMillisByHost.get(host.getKey());
            if (min == null) {
                out.add(host.getKey() + ": request to a host outside the generated registry");
                continue;
            }
            List<OriginRequest> sorted = host.getValue().stream()
                    .sorted(Comparator.comparingLong(OriginRequest::startedAtMillis)).toList();
            for (int i = 1; i < sorted.size(); i++) {
                OriginRequest prev = sorted.get(i - 1);
                OriginRequest next = sorted.get(i);
                long gap = next.startedAtMillis() - prev.startedAtMillis();
                if (next.startedAtMillis() + TOLERANCE_MILLIS < prev.startedAtMillis() + prev.totalMillis()) {
                    out.add(host.getKey() + ": overlap at " + next.path());
                } else if (gap + TOLERANCE_MILLIS < min) {
                    out.add(host.getKey() + ": gap " + gap + " ms < " + min + " ms before " + next.path());
                }
            }
        }
        return out;
    }
}
