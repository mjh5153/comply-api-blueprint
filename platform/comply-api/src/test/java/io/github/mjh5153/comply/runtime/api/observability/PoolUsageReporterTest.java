package io.github.mjh5153.comply.runtime.api.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.PoolUsage;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"OBS-22"})
class PoolUsageReporterTest {
    @Test
    @Tag("OBS-22")
    void OBS22_eachConfiguredPoolLogsItsUsageAsAWholePercentage() {
        LogCapture logs = LogCapture.start();
        try {
            new PoolUsageReporter(List.of(
                    () -> Optional.of(new PoolUsage("main", 8, 10)),
                    () -> Optional.of(new PoolUsage("relay", 0, 1)),
                    Optional::empty)).report();

            List<Map<String, Object>> events = logs.events("db_pool_usage");
            assertThat(events).hasSize(2);
            assertThat(events.get(0)).containsEntry("pool", "main").containsEntry("active", 8)
                    .containsEntry("max", 10).containsEntry("usage_pct", 80);
            assertThat(events.get(1)).containsEntry("pool", "relay").containsEntry("usage_pct", 0);
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("OBS-22")
    void OBS22_aPoolThatFailsToReportIsSkippedAndTheOthersStillLog() {
        LogCapture logs = LogCapture.start();
        try {
            new PoolUsageReporter(List.of(
                    () -> {
                        throw new IllegalStateException("closed");
                    },
                    () -> Optional.of(new PoolUsage("main", 3, 10)))).report();
            assertThat(logs.events("db_pool_usage")).extracting(e -> e.get("pool")).containsExactly("main");
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("OBS-22")
    void OBS22_usageIsActiveTimesHundredDividedByMaxRoundedDown() {
        assertThat(new PoolUsage("p", 2, 3).usagePct()).isEqualTo(66);
        assertThat(new PoolUsage("p", 0, 0).usagePct()).isZero();
    }
}
