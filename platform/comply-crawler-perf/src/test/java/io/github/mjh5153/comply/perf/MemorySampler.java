package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/** Samples used heap every second; peak RSS is the kernel's high-water mark (Linux only, null elsewhere). */
@Implements({"PERF-06"})
public final class MemorySampler implements AutoCloseable {
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "perf-memory-sampler");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong heapPeak = new AtomicLong();
    private final LongSupplier usedBytes;

    private MemorySampler(LongSupplier usedBytes) {
        this.usedBytes = usedBytes;
    }

    public static MemorySampler start() {
        return start(1_000, () -> ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
    }

    /** Test seam: a shorter interval and a fake source of used-heap bytes. */
    static MemorySampler start(long periodMillis, LongSupplier usedBytes) {
        MemorySampler sampler = new MemorySampler(usedBytes);
        sampler.timer.scheduleAtFixedRate(sampler::sample, 0, periodMillis, TimeUnit.MILLISECONDS);
        return sampler;
    }

    /** Test seam: the peak the background thread has recorded, without taking a sample here. */
    double recordedPeakMiB() {
        return heapPeak.get() / 1048576.0;
    }

    private void sample() {
        long used = usedBytes.getAsLong();
        heapPeak.accumulateAndGet(used, Math::max);
    }

    public double heapPeakMiB() {
        sample();
        return heapPeak.get() / 1048576.0;
    }

    public static double gcPauseMs() {
        long total = 0;
        for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
            total += Math.max(0, gc.getCollectionTime());
        }
        return total;
    }

    public static Double rssPeakMiB() {
        try {
            Path status = Path.of("/proc/self/status");
            return Files.exists(status) ? parseVmHwmMiB(Files.readString(status)) : null;
        } catch (IOException e) {
            return null;
        }
    }

    static Double parseVmHwmMiB(String procStatus) {
        for (String line : procStatus.split("\n")) {
            if (line.startsWith("VmHWM:")) {
                return Long.parseLong(line.replaceAll("[^0-9]", "")) / 1024.0;
            }
        }
        return null;
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }
}
