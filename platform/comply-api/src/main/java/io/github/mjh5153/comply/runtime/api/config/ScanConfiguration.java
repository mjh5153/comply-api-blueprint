package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.JdbcContextRepository;
import io.github.mjh5153.comply.adapters.jdbc.JdbcPublishedRulesetReader;
import io.github.mjh5153.comply.adapters.jdbc.JdbcScopeRepository;
import io.github.mjh5153.comply.scan.application.ContextService;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.ScopeService;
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
    ScopeService scopeService(JdbcScopeRepository scopes, JdbcContextRepository contexts) {
        return new ScopeService(scopes, contexts, Clock.systemUTC());
    }
}
