package io.github.mjh5153.comply.runtime.ingestion;

import com.google.cloud.storage.Storage;
import com.google.cloud.storage.StorageOptions;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetchLimits;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.HostRateLimiter;
import io.github.mjh5153.comply.adapters.fetch.SecureFetcher;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.jdbc.JdbcNormalizationRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceCheckRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceLock;
import io.github.mjh5153.comply.adapters.metadata.JacksonSourceMetadataReader;
import io.github.mjh5153.comply.adapters.normalize.ecfr.EcfrXmlParser;
import io.github.mjh5153.comply.adapters.normalize.oscal.OscalCatalogParser;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.adapters.registry.SourceRegistryLoader;
import io.github.mjh5153.comply.adapters.store.GcsRawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.CheckSource;
import io.github.mjh5153.comply.ingestion.application.IngestionRun;
import io.github.mjh5153.comply.ingestion.application.port.IngestionTelemetry;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.SourceFetcher;
import io.github.mjh5153.comply.ingestion.application.port.SourceLock;
import io.github.mjh5153.comply.ingestion.application.port.SourceMetadataReader;
import io.github.mjh5153.comply.ingestion.domain.RetryPolicy;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.normalization.application.NormalizationService;
import io.github.mjh5153.comply.normalization.application.port.CanonicalValidator;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.github.mjh5153.comply.normalization.application.port.NormalizationTelemetry;
import io.github.mjh5153.comply.normalization.domain.HipaaRecordBuilder;
import io.github.mjh5153.comply.normalization.domain.NistRecordBuilder;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * The ingestion job's object graph. The only place in main code that reaches the real network
 * ({@link FetcherNetwork#system()}) and Google Cloud Storage; the GCS beans are lazy, so a context that supplies its
 * own store never creates a Google client.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"ARCH-03"})
public class IngestionConfiguration {
    static final String PROJECT_URL = "https://github.com/mjh5153/comply-api-blueprint";

    static String userAgent(String version) {
        return "ComplyIngestion/" + version + " (+" + PROJECT_URL + ")";
    }

    @Bean
    Clock clock() {
        return SystemClock.utc();
    }

    @Bean
    Sleeper sleeper() {
        return Sleeper.system();
    }

    @Bean
    FetcherNetwork fetcherNetwork() {
        return FetcherNetwork.system();
    }

    @Bean
    SourceRegistry sourceRegistry() {
        return SourceRegistryLoader.fromClasspath();
    }

    @Bean
    SourceFetcher sourceFetcher(FetcherNetwork network, Clock clock, Sleeper sleeper,
            ObjectProvider<BuildProperties> build) {
        String version = Optional.ofNullable(build.getIfAvailable()).map(BuildProperties::getVersion).orElse("dev");
        return new SecureFetcher(network, FetchLimits.production(), RetryPolicy.standard(new SecureRandom()),
                new HostRateLimiter(clock, sleeper), sleeper, clock, userAgent(version),
                Path.of(System.getProperty("java.io.tmpdir")));
    }

    @Bean
    @Lazy
    Storage storage() {
        return StorageOptions.getDefaultInstance().getService();
    }

    @Bean
    @Lazy
    RawArtifactStore rawArtifactStore(Storage storage, @Value("${comply.ingestion.raw-bucket}") String bucket) {
        return new GcsRawArtifactStore(storage, bucket);
    }

    @Bean
    SourceCheckRepository sourceChecks(DataSource dataSource) {
        return new JdbcSourceCheckRepository(dataSource);
    }

    @Bean
    SourceLock sourceLock(DataSource dataSource) {
        return new JdbcSourceLock(dataSource);
    }

    @Bean
    SourceMetadataReader sourceMetadataReader() {
        return new JacksonSourceMetadataReader();
    }

    @Bean
    IngestionTelemetry ingestionTelemetry(ObservationRegistry observations, MeterRegistry meterRegistry) {
        return new MicrometerIngestionTelemetry(observations, meterRegistry);
    }

    @Bean
    NormalizationTelemetry normalizationTelemetry(ObservationRegistry observations, MeterRegistry meterRegistry) {
        return new MicrometerNormalizationTelemetry(observations, meterRegistry);
    }

    @Bean
    NormalizationRepository normalizationRepository(DataSource dataSource) {
        return new JdbcNormalizationRepository(dataSource);
    }

    @Bean
    CanonicalValidator canonicalValidator() {
        return new NetworkntCanonicalValidator();
    }

    @Bean
    NormalizationService normalizationService(SourceRegistry registry, SourceCheckRepository checks,
            RawArtifactStore store, SourceLock lock, CanonicalValidator validator,
            NormalizationRepository repository, NormalizationTelemetry telemetry, Clock clock) {
        return new NormalizationService(registry, checks, store, lock,
                List.of(new OscalCatalogParser(), new EcfrXmlParser()),
                List.of(new NistRecordBuilder(), new HipaaRecordBuilder()), validator, repository, telemetry, clock);
    }

    @Bean
    CheckSource checkSource(SourceFetcher fetcher, RawArtifactStore store, SourceCheckRepository checks,
            SourceMetadataReader metadata, Clock clock, SourceRegistry registry) {
        return new CheckSource(fetcher, store, checks, metadata, clock, registry.hash());
    }

    @Bean
    IngestionRun ingestionRun(SourceRegistry registry, CheckSource checkSource, SourceCheckRepository checks,
            SourceLock lock, IngestionTelemetry telemetry) {
        return new IngestionRun(registry, checkSource, checks, lock, telemetry);
    }
}
