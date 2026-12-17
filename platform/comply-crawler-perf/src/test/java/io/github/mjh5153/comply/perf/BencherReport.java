package io.github.mjh5153.comply.perf;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Writes run results as Bencher Metric Format v1: one benchmark per scenario, one entry per run. */
public final class BencherReport {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private BencherReport() {
    }

    public static void write(List<RunResult> results, Path file) {
        ObjectNode root = MAPPER.createObjectNode();
        for (RunResult run : results) {
            ArrayNode entries = root.has(run.scenario()) ? (ArrayNode) root.get(run.scenario())
                    : root.putArray(run.scenario());
            ObjectNode entry = entries.addObject();
            entry.putObject("parameters").put("sources", run.sources()).put("mode", run.mode());
            measures(entry.putObject("measures"), run);
        }
        try {
            Files.writeString(file, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void measures(ObjectNode m, RunResult run) {
        ChildResult c = run.child();
        value(m, "run-duration", c.runSeconds());
        value(m, "sources-per-minute", c.runSeconds() > 0 ? run.sources() * 60.0 / c.runSeconds() : 0);
        m.putObject("fetch-latency").put("p50", c.fetchP50Ms()).put("p95", c.fetchP95Ms()).put("p99", c.fetchP99Ms());
        m.putObject("origin-serve-time").put("p95", run.originServeP95Ms());
        value(m, "politeness-wait", c.sleptSeconds());
        value(m, "politeness-violations", run.politenessViolations());
        value(m, "politeness-first-gap-shortfall", run.firstGapShortfallMaxMs());
        value(m, "heap-peak", c.heapPeakMiB());
        if (c.rssPeakMiB() != null) {
            value(m, "rss-peak", c.rssPeakMiB());
        }
        value(m, "gc-pause", c.gcPauseMs());
        value(m, "bytes-fetched", c.bytesFetchedMiB());
        value(m, "unchanged-ratio", run.unchangedRatioPct());
        ObjectNode failures = m.putObject("failures");
        int total = 0;
        for (Map.Entry<String, Integer> failure : new java.util.TreeMap<>(run.failuresByClass()).entrySet()) {
            failures.put(failure.getKey().toLowerCase(java.util.Locale.ROOT), failure.getValue());
            total += failure.getValue();
        }
        failures.put("total", total);
        value(m, "retries", c.retries());
        value(m, "rate-limited", c.rateLimited());
        m.putObject("normalize-latency").put("p95", c.normalizeP95Ms());
        value(m, "exit-status", c.exitCode());
        value(m, "oom", run.oom() ? 1 : 0);
        value(m, "target-breaches", run.breaches().size());
    }

    private static void value(ObjectNode m, String name, double value) {
        m.putObject(name).put("value", value);
    }
}
