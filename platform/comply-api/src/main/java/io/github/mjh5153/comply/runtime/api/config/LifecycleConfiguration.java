package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.DisposerPool;
import io.github.mjh5153.comply.adapters.jdbc.JdbcDisposalStore;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.lifecycle.application.LegalHolds;
import io.github.mjh5153.comply.lifecycle.application.RetentionRun;
import io.github.mjh5153.comply.lifecycle.application.TenantDeletionService;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicies;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.observability.MeteredDispositionTelemetry;
import io.github.mjh5153.comply.shared.domain.SystemClock;
import io.micrometer.core.instrument.MeterRegistry;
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
@Implements({"DEC-DISPOSER-ROLE", "DATA-14", "DATA-15", "DATA-27"})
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
        raw.put(DispositionPolicyId.POL_OPS_ATTEMPT, usable(environment, POLICY + "pol-ops-attempt"));
        raw.put(DispositionPolicyId.POL_OUTBOX, usable(environment, POLICY + "pol-outbox"));
        raw.put(DispositionPolicyId.POL_TENANT_RESULT, usable(environment, POLICY + "pol-tenant-result"));
        // The backup retention is the same kind of owner-supplied duration; a bad one stops startup as well.
        return DispositionPolicies.of(raw, usable(environment, BACKUP));
    }

    /** The configured text, or null when blank. A set value that is not a positive duration names the key only. */
    private static String usable(Environment environment, String key) {
        String value = environment.getProperty(key);
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            Duration parsed = Duration.parse(value.trim());
            if (!parsed.isZero() && !parsed.isNegative()) {
                return value.trim();
            }
        } catch (DateTimeParseException e) {
            // Fall through: the message never carries the value or the parser's text.
        }
        throw new IllegalStateException(key + " must be a positive ISO-8601 duration");
    }

    @Bean
    DispositionTelemetry dispositionTelemetry(MeterRegistry registry, TenantRefHasher hasher) {
        return new MeteredDispositionTelemetry(registry, hasher);
    }

    @Bean
    RetentionRun retentionRun(JdbcDisposalStore store, DispositionPolicies policies, DispositionTelemetry telemetry,
            DerivedCopyRegistry registry) {
        return new RetentionRun(store, policies, telemetry, SystemClock.utc(), registry);
    }

    /** Every derived copy registers itself here; tenant deletion purges them all (DATA-15, DATA-27). */
    @Bean
    DerivedCopyRegistry derivedCopyRegistry() {
        return new DerivedCopyRegistry();
    }

    @Bean
    LegalHolds legalHolds(JdbcDisposalStore store) {
        return new LegalHolds(store, SystemClock.utc());
    }

    @Bean
    TenantDeletionService tenantDeletionService(JdbcDisposalStore store,
            @Value("${comply.operator-tenant-id:}") String operatorTenantId) {
        return new TenantDeletionService(store, SystemClock.utc(), operatorTenantId);
    }

}
