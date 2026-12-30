package io.github.mjh5153.comply.trace;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SpecRegister {
    /** Six-column register row; quote may itself contain '|' only inside the third column. */
    static final Pattern ROW = Pattern.compile(
            "^\\| ([A-Z]+-[A-Z0-9-]+) \\| ([^|]*) \\| (.*) \\| ([^|]*) \\| ([^|]*) \\| ([^|]*) \\|$");
    /** Any table line that looks like an attempted register row (starts with an ID-ish token and has 6 cells). */
    private static final Pattern ROW_LIKE = Pattern.compile("^\\| ([A-Z][^|]*?) \\| (P[0-5]\\+?|[^|]*) \\|.*\\|$");
    private static final Pattern HASH = Pattern.compile("^\\| Source SHA-256 \\| `([0-9a-f]{64})` \\|$");

    private final List<RequirementRow> rows;
    private final List<String> malformedLines;
    private final String recordedSourceHash;

    private SpecRegister(List<RequirementRow> rows, List<String> malformedLines, String recordedSourceHash) {
        this.rows = List.copyOf(rows);
        this.malformedLines = List.copyOf(malformedLines);
        this.recordedSourceHash = recordedSourceHash;
    }

    public static SpecRegister parse(String markdown) {
        List<RequirementRow> rows = new ArrayList<>();
        List<String> malformed = new ArrayList<>();
        String hash = null;
        for (String line : markdown.split("\n", -1)) {
            Matcher h = HASH.matcher(line);
            if (h.matches()) {
                hash = h.group(1);
                continue;
            }
            Matcher m = ROW.matcher(line);
            if (m.matches()) {
                rows.add(new RequirementRow(m.group(1), m.group(2).strip(), m.group(3).strip(), m.group(4).strip(),
                        m.group(5).strip(), m.group(6).strip()));
            } else if (isAttemptedRow(line)) {
                malformed.add(line);
            }
        }
        return new SpecRegister(rows, malformed, hash);
    }

    private static boolean isAttemptedRow(String line) {
        Matcher m = ROW_LIKE.matcher(line);
        return m.matches() && m.group(2).strip().matches("P[0-5]\\+?|RGW-[1-6]|PERF-1|RKG-[01]")
                && line.chars().filter(c -> c == '|').count() >= 7;
    }

    public List<RequirementRow> rows() {
        return rows;
    }

    public List<String> malformedLines() {
        return malformedLines;
    }

    public String recordedSourceHash() {
        return recordedSourceHash;
    }

    /** First row per flattened ID (duplicates are reported by RegisterRules). */
    public Map<String, RequirementRow> byFlatId() {
        Map<String, RequirementRow> map = new LinkedHashMap<>();
        rows.forEach(r -> map.putIfAbsent(r.flatId(), r));
        return map;
    }
}
