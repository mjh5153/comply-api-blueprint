package io.github.mjh5153.comply.runtime.worker;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.GoogleOidcVerifier;
import io.github.mjh5153.comply.adapters.identity.ScanCommandAuthenticator;
import io.github.mjh5153.comply.adapters.jdbc.JdbcFailures;
import io.github.mjh5153.comply.adapters.jdbc.ScanAdapters;
import io.github.mjh5153.comply.adapters.json.ScanRequestedV1Codec;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.worker.security.DenyAllPushAuthenticator;
import io.github.mjh5153.comply.runtime.worker.security.GoogleOidcPushAuthenticator;
import io.github.mjh5153.comply.runtime.worker.security.PushAuthenticator;
import io.github.mjh5153.comply.scan.application.EvidenceAssembler;
import io.github.mjh5153.comply.scan.application.ScanExecution;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.ScanCostPolicy;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires scan execution on the worker pool. The DataSource bean is the only one in this application and logs in as
 * worker_rw (decision 10); every adapter is built on it with the static ScanAdapters factories, so the worker never
 * holds the API's login and never creates the relay pool. Each adapter is wrapped so a database that is unavailable
 * reaches ScanExecution as a TransientFailure, which it answers with a redelivery (TEST-08). Nothing here refers to
 * fetching, ingestion or normalization (NG-10, NG-03).
 */
@Configuration(proxyBeanMethods = false)
@Implements({"REL-10", "TEST-08", "SEC-03", "FR-14", "OBS-16", "REL-06", "SEC-01"})
class WorkerConfiguration {
    @Bean
    ScanSettings scanSettings(@Value("${comply.scan.expiry}") Duration expiry,
            @Value("${comply.scan.stage-lease}") Duration stageLease,
            @Value("${comply.scan.estimated-completion-seconds}") int estimatedCompletionSeconds) {
        // The worker reads none of the intake settings; positive defaults satisfy the record's checks.
        return new ScanSettings(expiry, stageLease, estimatedCompletionSeconds, Duration.ofDays(7), Set.of(), 100,
                Duration.ofSeconds(30));
    }

    @Bean
    ScanMessageCodec scanMessageCodec(ObjectMapper mapper) {
        return new ScanRequestedV1Codec(mapper);
    }

    @Bean
    ScanCommandAuthenticator scanCommandAuthenticator() {
        return new ScanCommandAuthenticator();
    }

    /** The metered telemetry (OBS-11, OBS-13), with the scan.failed log event kept. */
    @Bean
    @ConditionalOnMissingBean(ScanTelemetry.class)
    ScanTelemetry scanTelemetry(MeterRegistry registry, TenantRefHasher hasher) {
        return new MicrometerWorkerTelemetry(registry, new WorkerScanTelemetry(hasher));
    }

    /** The same keyed tenant reference the API logs (decision 15); the key comes from Secret Manager. */
    @Bean
    TenantRefHasher tenantRefHasher(@Value("${comply.tenant-ref-key}") String key) {
        return TenantRefHasher.fromConfiguredKey(key);
    }

    @Bean
    ScanCostPolicy scanCostPolicy(@Value("${comply.ai.cost.input-micros-per-1k:0}") long input,
            @Value("${comply.ai.cost.output-micros-per-1k:0}") long output,
            @Value("${comply.cost.runtime-micros-per-second:30}") long runtime,
            @Value("${comply.cost.scan-budget-micros:5000}") long budget) {
        return new ScanCostPolicy(new CostModel(input, output, runtime), budget);
    }

    @Bean
    @ConditionalOnMissingBean(PushAuthenticator.class)
    PushAuthenticator pushAuthenticator(@Value("${comply.push-auth.audience:}") String audience,
            @Value("${comply.push-auth.email:}") String email) {
        return pushAuthenticatorFor(audience, email);
    }

    /** Both settings set: verify the push identity's Google token. Either unset: refuse every push (SEC-04). */
    static PushAuthenticator pushAuthenticatorFor(String audience, String email) {
        if (audience == null || audience.isBlank() || email == null || email.isBlank()) {
            return new DenyAllPushAuthenticator();
        }
        return new GoogleOidcPushAuthenticator(GoogleOidcVerifier.google(audience.strip(), Set.of(email.strip())));
    }

    @Bean
    ScanRepository scanRepository(DataSource workerPool) {
        return JdbcFailures.translating(ScanRepository.class, ScanAdapters.scanRepository(workerPool));
    }

    @Bean
    ScanResultRepository scanResultRepository(DataSource workerPool) {
        return JdbcFailures.translating(ScanResultRepository.class, ScanAdapters.scanResultRepository(workerPool));
    }

    @Bean
    ContextRepository contextRepository(DataSource workerPool) {
        return JdbcFailures.translating(ContextRepository.class, ScanAdapters.contextRepository(workerPool));
    }

    @Bean
    ScopeRepository scopeRepository(DataSource workerPool) {
        return JdbcFailures.translating(ScopeRepository.class, ScanAdapters.scopeRepository(workerPool));
    }

    @Bean
    PublishedRulesetReader publishedRulesetReader(DataSource workerPool) {
        return JdbcFailures.translating(PublishedRulesetReader.class, ScanAdapters.publishedRulesetReader(workerPool));
    }

    /** The worker's derived copies (DATA-25): the evidence bundle cache registers itself here. */
    @Bean
    DerivedCopyRegistry derivedCopyRegistry() {
        return new DerivedCopyRegistry();
    }

    /** On the worker pool: only worker_rw may write the bundle table. Registered as a derived copy when a registry exists. */
    @Bean
    EvidenceBundleStore evidenceBundleStore(DataSource workerPool, ObjectProvider<DerivedCopyRegistry> registry) {
        return JdbcFailures.translating(EvidenceBundleStore.class, ScanAdapters.evidenceBundleStore(workerPool,
                SystemClock.utc(), Optional.ofNullable(registry.getIfAvailable())));
    }

    @Bean
    ScanExecution scanExecution(ScanRepository scans, ScanResultRepository results, ContextRepository contexts,
            ScopeRepository scopes, PublishedRulesetReader reader, EvidenceBundleStore store, ScanTelemetry telemetry,
            ScanSettings settings, ScanCostPolicy cost) {
        Clock clock = SystemClock.utc();
        return new ScanExecution(scans, results, contexts, scopes, reader, new EvidenceAssembler(reader, store, clock),
                telemetry, settings, cost, clock);
    }
}
