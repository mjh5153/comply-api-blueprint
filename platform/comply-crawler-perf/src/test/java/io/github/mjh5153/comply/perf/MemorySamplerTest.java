package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class MemorySamplerTest {

    @Test
    @Tag("PERF-06")
    void PERF06_peakRssComesFromTheKernelHighWaterMark() {
        String status = "Name:\tjava\nVmPeak:\t 4000000 kB\nVmHWM:\t  524288 kB\nVmRSS:\t  400000 kB\n";
        assertThat(MemorySampler.parseVmHwmMiB(status)).isEqualTo(512.0);
        assertThat(MemorySampler.parseVmHwmMiB("Name:\tjava\n")).isNull();
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theBackgroundSamplerRecordsAPeakThatNeverDrops() throws Exception {
        try (MemorySampler sampler = MemorySampler.start(25)) {
            Thread.sleep(150);
            double before = sampler.recordedPeakMiB();
            assertThat(before).isPositive();

            byte[][] garbage = new byte[8][];
            for (int i = 0; i < garbage.length; i++) {
                garbage[i] = new byte[8 * 1024 * 1024];
            }
            Thread.sleep(300);
            // Only the timer thread can have seen the 64 MiB: the test never samples inline here.
            double raised = sampler.recordedPeakMiB();
            assertThat(raised).isGreaterThan(before + 32);
            assertThat((Object[]) garbage).hasSize(8);

            garbage = null;
            System.gc();
            Thread.sleep(150);
            assertThat(sampler.recordedPeakMiB()).isGreaterThanOrEqualTo(raised);
        }
    }
}
