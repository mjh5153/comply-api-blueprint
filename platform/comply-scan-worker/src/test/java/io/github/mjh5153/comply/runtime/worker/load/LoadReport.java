package io.github.mjh5153.comply.runtime.worker.load;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The local load report: a header, the machine, one table row per matrix cell and the cached pass. */
@Implements({"TEST-10", "REL-13"})
record LoadReport(String machine, int cpus, String jdk, List<Cell> cells, Cached cached) {
    static final String HEADER = "local, single machine, model stubbed, not a production measurement";

    record Cell(int concurrency, String size, int scans, long p50Ms, long p95Ms, int errors, int refusals,
                long meanCostMicros) {
    }

    record Cached(int gets, long p95Ms) {
    }

    LoadReport {
        cells = List.copyOf(cells);
    }

    String render() {
        StringBuilder out = new StringBuilder();
        out.append("# P5a local load report\n\n");
        out.append("> ").append(HEADER).append(".\n\n");
        out.append("Machine: ").append(machine).append("\n");
        out.append("CPUs: ").append(cpus).append("\n");
        out.append("JDK: ").append(jdk).append("\n\n");
        out.append("Written by `LoadHarness`; checked in every build by `LoadReportTest`. ");
        out.append("Latency is accept to COMPLETED, measured by the client. Percentiles are nearest-rank.\n\n");
        out.append("| concurrency | size | scans | p50 ms | p95 ms | errors | refusals | mean cost micros |\n");
        out.append("|---|---|---|---|---|---|---|---|\n");
        for (Cell c : cells) {
            out.append("| ").append(c.concurrency()).append(" | ").append(c.size()).append(" | ").append(c.scans())
                    .append(" | ").append(c.p50Ms()).append(" | ").append(c.p95Ms()).append(" | ").append(c.errors())
                    .append(" | ").append(c.refusals()).append(" | ").append(c.meanCostMicros()).append(" |\n");
        }
        out.append("\nCached result retrieval: ").append(cached.gets()).append(" GETs, p95 ")
                .append(cached.p95Ms()).append(" ms\n");
        return out.toString();
    }

    static LoadReport parse(String text) {
        String machine = field(text, "Machine: ");
        int cpus = Integer.parseInt(field(text, "CPUs: "));
        String jdk = field(text, "JDK: ");
        List<Cell> cells = new ArrayList<>();
        Matcher row = Pattern.compile("(?m)^\\| (\\d+) \\| (\\w+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\| (\\d+) \\|$")
                .matcher(text);
        while (row.find()) {
            cells.add(new Cell(Integer.parseInt(row.group(1)), row.group(2), Integer.parseInt(row.group(3)),
                    Long.parseLong(row.group(4)), Long.parseLong(row.group(5)), Integer.parseInt(row.group(6)),
                    Integer.parseInt(row.group(7)), Long.parseLong(row.group(8))));
        }
        Matcher cached = Pattern.compile("Cached result retrieval: (\\d+) GETs, p95 (\\d+) ms").matcher(text);
        if (!cached.find()) {
            throw new IllegalArgumentException("no cached pass in the report");
        }
        return new LoadReport(machine, cpus, jdk, cells,
                new Cached(Integer.parseInt(cached.group(1)), Long.parseLong(cached.group(2))));
    }

    private static String field(String text, String prefix) {
        return text.lines().filter(l -> l.startsWith(prefix)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no '" + prefix.trim() + "' line"))
                .substring(prefix.length()).trim();
    }
}
