package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcContextRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcOutboxRelayRepository;
import io.github.mjh5153.comply.adapters.fetch.PubSubRestPublisher;
import io.github.mjh5153.comply.adapters.jdbc.JdbcPublishedRulesetReader;
import io.github.mjh5153.comply.adapters.jdbc.JdbcPublicationLedger;
import io.github.mjh5153.comply.adapters.jdbc.JdbcSourceFreshness;
import io.github.mjh5153.comply.scan.application.DerivedStateCheck;
import io.github.mjh5153.comply.scan.application.PublishedPointerReconciler;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScanAudit;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScanRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScanResultRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScopeRepository;
import io.github.mjh5153.comply.adapters.json.ScanRequestedV1Codec;
import io.github.mjh5153.comply.adapters.pubsub.UnconfiguredCommandPublisher;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.observability.LoggingScanTelemetry;
import io.github.mjh5153.comply.scan.application.ContextService;
import io.github.mjh5153.comply.scan.application.OutboxRelay;
import io.github.mjh5153.comply.scan.application.ScanAcceptance;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.ScanReplay;
import io.github.mjh5153.comply.runtime.api.security.ScanOperatorAccess;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.application.ScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.runtime.api.observability.MicrometerScanTelemetry;
import io.github.mjh5153.comply.observability.Traceparents;
import io.github.mjh5153.comply.runtime.api.observability.TracingCommandPublisher;
import io.github.mjh5153.comply.shared.application.port.TraceparentSource;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Tracer;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Wires the scan path services and settings from comply.scan.*, comply.context.* and comply.relay.*. */
@Configuration(proxyBeanMethods = false)
@Implements({"SCAN-15", "CTX-04", "DOM-02", "GCP-12", "DATA-42"})
public class ScanConfiguration {
    @Bean
    ScanSettings scanSettings(Environment environment,
            @Value("${comply.scan.expiry}") Duration expiry,
            @Value("${comply.scan.stage-lease}") Duration stageLease,
            @Value("${comply.scan.estimated-completion-seconds}") int estimatedCompletionSeconds,
            @Value("${comply.context.late-threshold}") Duration lateThreshold,
            @Value("${comply.relay.batch}") int relayBatch,
            @Value("${comply.relay.drain-age}") Duration drainAge) {
        List<String> named = Binder.get(environment)
                .bind("comply.context.named-use-cases", Bindable.listOf(String.class)).orElse(List.of());
        return new ScanSettings(expiry, stageLease, estimatedCompletionSeconds, lateThreshold,
                new HashSet<>(named), relayBatch, drainAge);
    }

    @Bean
    ContextService contextService(JdbcContextRepository contexts, JdbcPublishedRulesetReader published,
            ScanSettings settings) {
        return new ContextService(contexts, published, settings, SystemClock.utc());
    }

    @Bean
    ScanMessageCodec scanMessageCodec(ObjectMapper mapper) {
        return new ScanRequestedV1Codec(mapper);
    }

    @Bean
    ScanTelemetry scanTelemetry(TenantRefHasher hasher, MeterRegistry registry, DataSource dataSource) {
        return new LoggingScanTelemetry(hasher, new MicrometerScanTelemetry(registry, JdbcClient.create(dataSource)));
    }

    /**
     * No Pub/Sub project: every publish fails and the outbox drain delivers instead (DEC-RELAY). With a project, the
     * REST publisher with a bearer token from the metadata server, no connection retry and no retry loop (SCAN-14).
     */
    @Bean
    CommandPublisher commandPublisher(@Value("${comply.pubsub.project:}") String project,
            @Value("${comply.pubsub.endpoint}") String endpoint, @Value("${comply.pubsub.timeout}") Duration timeout) {
        if (project == null || project.isBlank()) {
            return new UnconfiguredCommandPublisher();
        }
        return PubSubRestPublisher.forCloudRun(endpoint, project, timeout);
    }

    @Bean
    TraceparentSource traceparentSource(ObjectProvider<Tracer> tracer) {
        return () -> {
            Tracer t = tracer.getIfAvailable();
            return t == null ? Optional.empty() : Traceparents.current(t);
        };
    }

    @Bean
    OutboxRelay outboxRelay(CommandPublisher publisher, JdbcOutboxRelayRepository outbox, JdbcScanRepository scans,
            ScanMessageCodec codec, ScanTelemetry telemetry, ScanSettings settings,
            @Value("${comply.pubsub.topic}") String topic, TraceparentSource traceparents) {
        return new OutboxRelay(new TracingCommandPublisher(publisher, traceparents), outbox, scans, codec, telemetry, settings, topic, SystemClock.utc());
    }

    @Bean
    ScanReplay scanReplay(OutboxRelay relay, JdbcScanAudit audit) {
        return new ScanReplay(relay, audit, SystemClock.utc());
    }

    @Bean
    ScanOperatorAccess scanOperatorAccess(@Value("${comply.operator-tenant-id:}") String operatorTenantId) {
        return new ScanOperatorAccess(operatorTenantId);
    }

    @Bean
    ScanAcceptance scanAcceptance(JdbcContextRepository contexts, JdbcScopeRepository scopes,
            JdbcPublishedRulesetReader published, JdbcScanRepository scans, ScanMessageCodec codec,
            OutboxRelay relay, ScanTelemetry telemetry, ScanSettings settings) {
        return new ScanAcceptance(contexts, scopes, published, scans, codec, relay, telemetry, settings,
                SystemClock.utc());
    }

    @Bean
    ScanReads scanReads(JdbcScanRepository scans, JdbcScanResultRepository results, ScanSettings settings) {
        return new ScanReads(scans, results, settings, SystemClock.utc());
    }

    @Bean
    DerivedStateCheck derivedStateCheck(DataSource dataSource) {
        return new DerivedStateCheck(new PublishedPointerReconciler(new JdbcPublicationLedger(dataSource)),
                new JdbcSourceFreshness(dataSource), SystemClock.utc());
    }

    @Bean
    ScopeService scopeService(JdbcScopeRepository scopes, JdbcContextRepository contexts) {
        return new ScopeService(scopes, contexts, SystemClock.utc());
    }
}
