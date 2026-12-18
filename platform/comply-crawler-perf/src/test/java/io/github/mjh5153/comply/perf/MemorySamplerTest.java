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
    void PERF06_theBackgroundSamplerKeepsTheHighestHeapItSaw() throws Exception {
        long mib = 1048576L;
        java.util.concurrent.atomic.AtomicLong used = new java.util.concurrent.atomic.AtomicLong(100 * mib);
        try (MemorySampler sampler = MemorySampler.start(5, used::get)) {
            awaitPeak(sampler, 100);
            used.set(300 * mib);
            awaitPeak(sampler, 300);
            used.set(50 * mib);
            Thread.sleep(100);
            // The timer thread has sampled the drop several times; the peak must not follow it down.
            assertThat(sampler.recordedPeakMiB()).isEqualTo(300.0);
        }
    }

    private static void awaitPeak(MemorySampler sampler, double expectedMiB) throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (sampler.recordedPeakMiB() < expectedMiB && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(sampler.recordedPeakMiB()).isEqualTo(expectedMiB);
    }
}
