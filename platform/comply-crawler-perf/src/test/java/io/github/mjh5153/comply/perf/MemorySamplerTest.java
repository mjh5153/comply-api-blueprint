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
    void PERF06_theSamplerKeepsTheHighestHeapItSaw() throws Exception {
        try (MemorySampler sampler = MemorySampler.start()) {
            byte[][] garbage = new byte[8][];
            for (int i = 0; i < garbage.length; i++) {
                garbage[i] = new byte[1024 * 1024];
            }
            Thread.sleep(1_200);
            assertThat(sampler.heapPeakMiB()).isPositive();
            assertThat((Object[]) garbage).hasSize(8);
        }
    }
}
