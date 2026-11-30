package io.github.mjh5153.comply.runtime.worker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.observability.TenantRefHasher;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A scan measurement that fails is counted and warned about by class name only (FR-14, OBS-16, OBS-03). */
@Implements({"FR-14", "OBS-16"})
class MeasurementFailureSignalTest {
    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aFailedMeasurementIsCountedWithoutTagsAndWarnedAboutByClassNameOnly() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerWorkerTelemetry telemetry = new MicrometerWorkerTelemetry(registry,
                new WorkerScanTelemetry(TenantRefHasher.fromConfiguredKey("test-key-test-key-test-key-0123456789")));
        LogCapture logs = LogCapture.start();
        try {
            telemetry.measurementFailed("IllegalStateException");

            assertThat(registry.find("comply.scan.measurement_failures").counter().count()).isEqualTo(1.0);
            assertThat(registry.find("comply.scan.measurement_failures").counter().getId().getTags()).isEmpty();
            List<Map<String, Object>> events = logs.events("scan.measurement.failed");
            assertThat(events).hasSize(1);
            assertThat(events.get(0)).containsEntry("error_type", "IllegalStateException")
                    .doesNotContainKeys("tenant_ref", "tenant_id", "exception", "stack_trace");
        } finally {
            logs.stop();
        }
    }
}
