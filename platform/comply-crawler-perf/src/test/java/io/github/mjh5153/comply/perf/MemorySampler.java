package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Samples used heap every second; peak RSS is the kernel's high-water mark (Linux only, null elsewhere). */
public final class MemorySampler implements AutoCloseable {
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "perf-memory-sampler");
        t.setDaemon(true);
        return t;
    });
    private final AtomicLong heapPeak = new AtomicLong();

    private MemorySampler() {
    }

    public static MemorySampler start() {
        MemorySampler sampler = new MemorySampler();
        sampler.timer.scheduleAtFixedRate(sampler::sample, 0, 1, TimeUnit.SECONDS);
        return sampler;
    }

    private void sample() {
        long used = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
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
