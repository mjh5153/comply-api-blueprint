package io.github.mjh5153.comply.perf;

import io.github.mjh5153.comply.Implements;
import com.google.cloud.NoCredentials;
import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.adapters.store.GcsRawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Extra configuration for the perf child (PERF-07): the network, registry, raw store, clock offset, sleeper and
 * meter registry are swapped; everything else is the production object graph. Deliberately not a configuration class: only PerfCrawler,
 * which passes this class explicitly, gets these beans. LiveHostIsolationTest enforces that.
 */
@Implements({"PERF-07"})
final class PerfBeans {
    private static volatile ChildConfig config;
    static final RecordingSleeper SLEEPER = new RecordingSleeper(Sleeper.system());

    static void use(ChildConfig current) {
        config = current;
    }

    private static ChildConfig config() {
        return Objects.requireNonNull(config, "call PerfBeans.use(config) before starting the job");
    }

    @Bean
    @Primary
    FetcherNetwork perfFetcherNetwork() throws Exception {
        try (var in = Files.newInputStream(config().rootPem())) {
            X509Certificate root = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
            return PerfNetwork.forOrigin(config().originPort(), root);
        }
    }

    @Bean
    @Primary
    SourceRegistry perfSourceRegistry() throws IOException {
        Map<String, String> files = new TreeMap<>();
        try (Stream<Path> list = Files.list(config().registryDir())) {
            for (Path p : list.filter(p -> p.toString().endsWith(".yaml")).toList()) {
                files.put(p.getFileName().toString(), Files.readString(p, StandardCharsets.UTF_8));
            }
        }
        return SourceRegistryLoader.fromYaml(files);
    }

    @Bean
    @Primary
    RawArtifactStore perfRawArtifactStore() {
        Storage storage = StorageOptions.newBuilder().setHost(config().gcsEndpoint()).setProjectId("comply-perf")
                .setCredentials(NoCredentials.getInstance()).build().getService();
        return new GcsRawArtifactStore(storage, config().bucket());
    }

    /** A real, ticking clock; only shifted for the priming run (spec D6, plan D7). */
    @Bean
    @Primary
    Clock perfClock() {
        return Clock.offset(SystemClock.utc(), config().clockOffset());
    }

    @Bean
    @Primary
    Sleeper perfSleeper() {
        return SLEEPER;
    }

    /** One registry for the run: per-source tags dropped so percentiles cover every fetch. */
    @Bean
    @Primary
    MeterRegistry perfMeters() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(MeterFilter.ignoreTags("source_id")).meterFilter(new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig base) {
                if (id.getName().equals("comply.fetch.duration") || id.getName().equals("comply.normalization.duration")) {
                    return DistributionStatisticConfig.builder().percentiles(0.5, 0.95, 0.99).build().merge(base);
                }
                return base;
            }
        });
        return registry;
    }
}
