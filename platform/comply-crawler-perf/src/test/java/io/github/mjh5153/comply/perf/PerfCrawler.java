package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.runtime.ingestion.ComplyIngestionApplication;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.distribution.ValueAtPercentile;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** The crawler child: the production job plus PerfBeans, one run, then measurements to a JSON file. */
public final class PerfCrawler {
    private PerfCrawler() {
    }

    public static void main(String[] args) throws Exception {
        ChildConfig config = ChildConfig.read(Path.of(args[0]));
        PerfBeans.use(config);
        try (MemorySampler sampler = MemorySampler.start()) {
            long started = System.nanoTime();
            ConfigurableApplicationContext context = new SpringApplicationBuilder(
                    ComplyIngestionApplication.class, PerfBeans.class)
                    .properties("COMPLY_DB_URL=" + config.dbUrl(), "COMPLY_DB_USER=" + config.dbUser(),
                            "COMPLY_DB_PASSWORD=" + config.dbPassword())
                    .run();
            double runSeconds = (System.nanoTime() - started) / 1e9;
            MeterRegistry meters = context.getBean(MeterRegistry.class);
            Timer fetch = meters.find("comply.fetch.duration").timer();
            Timer normalize = meters.find("comply.normalization.duration").timer();
            ChildResult result = new ChildResult(0, runSeconds,
                    percentileMs(fetch, 0.5), percentileMs(fetch, 0.95), percentileMs(fetch, 0.99),
                    percentileMs(normalize, 0.95), PerfBeans.SLEEPER.seconds(), sampler.heapPeakMiB(),
                    MemorySampler.rssPeakMiB(), MemorySampler.gcPauseMs(),
                    count(meters, "comply.fetch.bytes") / 1048576.0, count(meters, "comply.fetch.retries"),
                    count(meters, "comply.fetch.rate.limited"));
            int exit = SpringApplication.exit(context);
            result.withExitCode(exit).write(config.resultFile());
            System.exit(exit);
        }
    }

    static double percentileMs(Timer timer, double p) {
        if (timer == null) {
            return 0;
        }
        for (ValueAtPercentile v : timer.takeSnapshot().percentileValues()) {
            if (Math.abs(v.percentile() - p) < 1e-9) {
                return v.value(TimeUnit.MILLISECONDS);
            }
        }
        return 0;
    }

    static double count(MeterRegistry meters, String name) {
        return meters.find(name).counters().stream().mapToDouble(c -> c.count()).sum();
    }
}
