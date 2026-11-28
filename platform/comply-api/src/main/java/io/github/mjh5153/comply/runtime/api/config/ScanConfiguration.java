package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcContextRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcOutboxRelayRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcPublishedRulesetReader;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScanRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScanResultRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScopeRepository;
import io.github.mjh5153.comply.adapters.json.ScanRequestedV1Codec;
import io.github.mjh5153.comply.adapters.pubsub.UnconfiguredCommandPublisher;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.observability.LoggingScanTelemetry;
import io.github.mjh5153.comply.scan.application.ContextService;
import io.github.mjh5153.comply.scan.application.OutboxRelay;
import io.github.mjh5153.comply.scan.application.ScanAcceptance;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.scan.application.port.ScanMessageCodec;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.application.ScopeService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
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
@Implements({"SCAN-15", "CTX-04", "DOM-02"})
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
        return new ContextService(contexts, published, settings, Clock.systemUTC());
    }

    @Bean
    ScanMessageCodec scanMessageCodec(ObjectMapper mapper) {
        return new ScanRequestedV1Codec(mapper);
    }

    @Bean
    ScanTelemetry scanTelemetry(TenantRefHasher hasher) {
        return new LoggingScanTelemetry(hasher);
    }

    /** No Pub/Sub project: every publish fails and the outbox drain delivers instead (DEC-RELAY). */
    @Bean
    CommandPublisher commandPublisher() {
        return new UnconfiguredCommandPublisher();
    }

    @Bean
    OutboxRelay outboxRelay(CommandPublisher publisher, JdbcOutboxRelayRepository outbox, JdbcScanRepository scans,
            ScanTelemetry telemetry, ScanSettings settings, @Value("${comply.pubsub.topic}") String topic) {
        return new OutboxRelay(publisher, outbox, scans, telemetry, settings, topic, Clock.systemUTC());
    }

    @Bean
    ScanAcceptance scanAcceptance(JdbcContextRepository contexts, JdbcScopeRepository scopes,
            JdbcPublishedRulesetReader published, JdbcScanRepository scans, ScanMessageCodec codec,
            OutboxRelay relay, ScanTelemetry telemetry, ScanSettings settings) {
        return new ScanAcceptance(contexts, scopes, published, scans, codec, relay, telemetry, settings,
                Clock.systemUTC());
    }

    @Bean
    ScanReads scanReads(JdbcScanRepository scans, JdbcScanResultRepository results, ScanSettings settings) {
        return new ScanReads(scans, results, settings, Clock.systemUTC());
    }

    @Bean
    ScopeService scopeService(JdbcScopeRepository scopes, JdbcContextRepository contexts) {
        return new ScopeService(scopes, contexts, Clock.systemUTC());
    }
}
