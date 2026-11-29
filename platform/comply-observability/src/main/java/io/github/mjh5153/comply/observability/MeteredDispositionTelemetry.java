package io.github.mjh5153.comply.observability;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DispositionTelemetry;
import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Disposition counts and failures. Metric tags are policy and outcome only; logs carry the keyed tenant reference, the
 * policy id and counts, and name a failure by its simple class name without attaching it (OBS-03). Lives here, not in
 * the API package, because the failing tenant arrives as a TenantId.
 */
@Implements({"DATA-14", "OBS-03"})
public final class MeteredDispositionTelemetry implements DispositionTelemetry {
    private static final Logger LOG = LoggerFactory.getLogger(MeteredDispositionTelemetry.class);

    private final MeterRegistry registry;
    private final TenantRefHasher hasher;

    public MeteredDispositionTelemetry(MeterRegistry registry, TenantRefHasher hasher) {
        this.registry = registry;
        this.hasher = hasher;
    }

    @Override
    public void records(DispositionPolicyId policy, DispositionOutcome outcome, long count) {
        registry.counter("comply.disposition.records", "policy", policy.name().toLowerCase(Locale.ROOT),
                "outcome", outcome.name().toLowerCase(Locale.ROOT)).increment(count);
        LOG.info("disposition records", kv("policy_id", policy.id()), kv("outcome", outcome.name()),
                kv("record_count", count));
    }

    @Override
    public void tenantFailed(TenantId tenant, String failureType) {
        registry.counter("comply.disposition.failures", "scope", "tenant").increment();
        LOG.error("disposition failed for a tenant", kv("tenant_ref", hasher.refFor(tenant)),
                kv("failure_type", failureType));
    }

    @Override
    public void catalogFailed(String failureType) {
        registry.counter("comply.disposition.failures", "scope", "catalog").increment();
        LOG.error("disposition failed for shared agent records", kv("failure_type", failureType));
    }
}
