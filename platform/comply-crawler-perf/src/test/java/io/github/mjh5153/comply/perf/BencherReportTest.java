package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BencherReportTest {

    @Test
    @Tag("PERF-05")
    void PERF05_theReportIsBencherMetricFormatWithEveryMeasure(@TempDir Path dir) throws Exception {
        ChildResult child = new ChildResult(0, 420, 110, 250, 900, 80, 300, 350, 610.0, 1200, 12.5, 1, 0);
        RunResult run = new RunResult("load-warm-1x", 50, "container", child, false, false, 0, 434, 40, 94,
                Map.of("TRANSIENT", 2), List.of());
        Path file = dir.resolve("results.json");

        BencherReport.write(List.of(run), file);

        JsonNode entry = new ObjectMapper().readTree(Files.readString(file)).get("load-warm-1x").get(0);
        assertThat(entry.get("parameters").get("sources").asInt()).isEqualTo(50);
        JsonNode m = entry.get("measures");
        assertThat(m.get("run-duration").get("value").asDouble()).isEqualTo(420);
        assertThat(m.get("fetch-latency").get("p95").asDouble()).isEqualTo(250);
        assertThat(m.get("politeness-violations").get("value").asDouble()).isZero();
        assertThat(m.get("politeness-first-gap-shortfall").get("value").asDouble()).isEqualTo(434);
        assertThat(m.get("target-breaches").get("value").asDouble()).isZero();
        assertThat(m.get("rss-peak").get("value").asDouble()).isEqualTo(610);
        assertThat(m.get("failures").get("transient").asDouble()).isEqualTo(2);
        assertThat(m.fieldNames()).toIterable().contains("sources-per-minute", "origin-serve-time",
                "politeness-wait", "heap-peak", "gc-pause", "bytes-fetched", "unchanged-ratio", "retries",
                "rate-limited", "normalize-latency", "exit-status", "oom");
    }

    @Test
    @Tag("PERF-05")
    void PERF05_aNullRssIsOmittedAndSameScenarioEntriesShareOneArray(@TempDir Path dir) throws Exception {
        ChildResult child = new ChildResult(0, 60, 1, 2, 3, 4, 5, 100, null, 6, 7, 0, 0);
        RunResult a = new RunResult("ramp", 50, "container", child, false, false, 0, 0, 0, 90, Map.of(),
                List.of("x", "y"));
        RunResult b = new RunResult("ramp", 100, "container", child, true, false, 0, 0, 0, 90, Map.of(), List.of());
        Path file = dir.resolve("results.json");

        BencherReport.write(List.of(a, b), file);

        JsonNode entries = new ObjectMapper().readTree(Files.readString(file)).get("ramp");
        assertThat(entries).hasSize(2);
        assertThat(entries.get(0).get("measures").has("rss-peak")).isFalse();
        assertThat(entries.get(0).get("measures").get("target-breaches").get("value").asInt()).isEqualTo(2);
        assertThat(entries.get(0).get("measures").get("sources-per-minute").get("value").asDouble()).isEqualTo(50);
        assertThat(entries.get(1).get("parameters").get("sources").asInt()).isEqualTo(100);
        assertThat(entries.get(1).get("measures").get("oom").get("value").asInt()).isEqualTo(1);
    }
}
