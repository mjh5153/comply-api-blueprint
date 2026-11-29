package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.DisposerPool;
import io.github.mjh5153.comply.adapters.jdbc.JdbcDisposalStore;
import io.github.mjh5153.comply.lifecycle.application.RetentionRun;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.observability.MeteredDispositionTelemetry;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * The retention run and its disposer pool (DEC-DISPOSER-ROLE). Durations come from owner-supplied configuration and may
 * be blank (the policy then disposes nothing); a value that is set but unusable stops startup. Failures name the
 * property key and never a value.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "DATA-27"})
public class LifecycleConfiguration {
    private static final String POLICY = "comply.disposition.policy.";
    private static final String BACKUP = "comply.disposition.backup-retention";

    /** Closed with the context. Not a DataSource bean: see {@link DisposerPool}. */
    @Bean(destroyMethod = "close")
    DisposerPool disposerPool(@Value("${comply.disposer-db.url:}") String url,
            @Value("${comply.disposer-db.username:}") String username,
            @Value("${comply.disposer-db.password:}") String password,
            @Value("${comply.disposer-pool-size:1}") int poolSize) {
        return DisposerPool.configured(url, username, password, poolSize);
    }

    @Bean
    JdbcDisposalStore jdbcDisposalStore(DisposerPool pool) {
        return new JdbcDisposalStore(pool);
    }

    @Bean
    DispositionPolicies dispositionPolicies(Environment environment) {
        Map<DispositionPolicyId, String> raw = new EnumMap<>(DispositionPolicyId.class);
        raw.put(DispositionPolicyId.POL_OPS_ATTEMPT, environment.getProperty(POLICY + "pol-ops-attempt"));
        raw.put(DispositionPolicyId.POL_OUTBOX, environment.getProperty(POLICY + "pol-outbox"));
        raw.put(DispositionPolicyId.POL_TENANT_RESULT, environment.getProperty(POLICY + "pol-tenant-result"));
        DispositionPolicies policies;
        try {
            policies = DispositionPolicies.of(raw);
        } catch (IllegalArgumentException e) {
            // The core message names the policy and never the value.
            throw new IllegalStateException(POLICY + " has an unusable duration: " + e.getMessage());
        }
        String backup = environment.getProperty(BACKUP);
        if (backup != null && !backup.isBlank()) {
            try {
                if (Duration.parse(backup.trim()).isZero() || Duration.parse(backup.trim()).isNegative()) {
                    throw new IllegalStateException(BACKUP + " must be a positive ISO-8601 duration");
                }
            } catch (DateTimeParseException e) {
                throw new IllegalStateException(BACKUP + " must be a positive ISO-8601 duration");
            }
        }
        return policies;
    }

    @Bean
    DispositionTelemetry dispositionTelemetry(MeterRegistry registry, TenantRefHasher hasher) {
        return new MeteredDispositionTelemetry(registry, hasher);
    }

    @Bean
    RetentionRun retentionRun(JdbcDisposalStore store, DispositionPolicies policies, DispositionTelemetry telemetry) {
        return new RetentionRun(store, policies, telemetry, Clock.systemUTC());
    }
}
