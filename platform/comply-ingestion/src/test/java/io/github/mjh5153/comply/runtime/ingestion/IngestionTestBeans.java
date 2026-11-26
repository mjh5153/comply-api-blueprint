package io.github.mjh5153.comply.runtime.ingestion;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.FetcherNetwork;
import io.github.mjh5153.comply.adapters.fetch.Sleeper;
import io.github.mjh5153.comply.adapters.jdbc.JdbcNormalizationRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceCheckRepository;
import io.github.mjh5153.comply.ingestion.application.port.RawArtifactStore;
import io.github.mjh5153.comply.ingestion.application.port.SourceCheckRepository;
import io.github.mjh5153.comply.ingestion.domain.SourceRegistry;
import io.github.mjh5153.comply.normalization.application.port.NormalizationRepository;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Clock;
import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Extra configuration source for job tests (TEST-16, PRE-06): no live host, no Google client, no real sleeping.
 * Deliberately not {@code @Configuration}: the application's component scan covers this package, and only tests
 * that pass this class explicitly may get these beans. LiveHostIsolationTest enforces that every job test does.
 */
@Implements({"TEST-16", "PRE-06"})
final class IngestionTestBeans {
    private static volatile IngestionFixture fixture;

    static void use(IngestionFixture current) {
        fixture = current;
    }

    private static IngestionFixture fixture() {
        return Objects.requireNonNull(fixture, "call IngestionTestBeans.use(fixture) before starting the job");
    }

    @Bean
    @Primary
    FetcherNetwork testFetcherNetwork() {
        return fixture().upstreams.network();
    }

    @Bean
    @Primary
    Clock testClock() {
        return fixture().clock;
    }

    @Bean
    @Primary
    Sleeper testSleeper() {
        return fixture().sleeper();
    }

    @Bean
    @Primary
    SourceRegistry testSourceRegistry() {
        return fixture().registry;
    }

    @Bean
    @Primary
    RawArtifactStore testRawArtifactStore() {
        return fixture().store;
    }

    @Bean
    @Primary
    SourceCheckRepository testSourceChecks(DataSource dataSource) {
        return new FailingSourceChecks(new JdbcSourceCheckRepository(dataSource), fixture().failRecordsFor);
    }

    @Bean
    @Primary
    NormalizationRepository testNormalizations(DataSource dataSource) {
        return new FailingNormalizations(new JdbcNormalizationRepository(dataSource), fixture().failNormalizations,
                fixture().normalizationError);
    }

    /** Joins Boot's batch span processor next to any configured exporter; never replaces one. */
    @Bean
    SpanExporter testSpanExporter() {
        return fixture().spans;
    }
}
