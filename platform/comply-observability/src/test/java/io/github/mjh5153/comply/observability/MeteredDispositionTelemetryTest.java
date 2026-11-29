package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.lifecycle.domain.DispositionOutcome;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class MeteredDispositionTelemetryTest {
    @Test
    @Tag("DATA-14")
    void DATA14_recordsCounterCarriesTheLowerCasePolicyIdAndOutcomeUnderTheTagGuard() {
        MeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(new ComplyMeterTagGuard());
        MeteredDispositionTelemetry telemetry = new MeteredDispositionTelemetry(registry,
                TenantRefHasher.fromConfiguredKey("test-tenant-ref-key-0123456789abcdef0123456789"));

        telemetry.records(DispositionPolicyId.POL_OUTBOX, DispositionOutcome.DISPOSED, 3);
        telemetry.records(DispositionPolicyId.POL_TENANT_RESULT, DispositionOutcome.BLOCKED_BY_HOLD, 1);
        telemetry.tenantFailed(new TenantId(UUID.randomUUID()), "IllegalStateException");
        telemetry.catalogFailed("IllegalStateException");

        assertThat(registry.get("comply.disposition.records").tags("policy", "pol-outbox", "outcome", "disposed")
                .counter().count()).isEqualTo(3.0);
        assertThat(registry.get("comply.disposition.records")
                .tags("policy", "pol-tenant-result", "outcome", "blocked_by_hold").counter().count()).isEqualTo(1.0);
        assertThat(registry.find("comply.disposition.records").tagKeys("policy", "outcome").meters()).hasSize(2);
        assertThat(registry.find("comply.disposition.failures").meters())
                .as("no approved metric carries a failure, so there is none").isEmpty();
        assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getName())
                .isEqualTo("comply.disposition.records"));
    }
}
