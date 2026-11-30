package io.github.mjh5153.comply.runtime.api.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.PoolUsage;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/** Logs one db_pool_usage event per configured pool every 60 s (OBS-22, DEC-LOG-METRICS). */
@Implements({"OBS-22"})
public final class PoolUsageReporter {
    private static final Logger LOG = LoggerFactory.getLogger(PoolUsageReporter.class);

    private final List<Supplier<Optional<PoolUsage>>> pools;

    public PoolUsageReporter(List<Supplier<Optional<PoolUsage>>> pools) {
        this.pools = List.copyOf(pools);
    }

    @Scheduled(fixedDelayString = "PT60S", initialDelayString = "PT60S")
    public void report() {
        for (Supplier<Optional<PoolUsage>> pool : pools) {
            Optional<PoolUsage> usage;
            try {
                usage = pool.get();
            } catch (RuntimeException e) {
                continue;
            }
            usage.ifPresent(u -> LOG.info("db pool usage",
                    kv("event", "db_pool_usage"),
                    kv("pool", u.pool()),
                    kv("active", u.active()),
                    kv("max", u.max()),
                    kv("usage_pct", u.usagePct())));
        }
    }
}
