package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ComplyMeterTagGuardTest {

    /** OBS-29, decision 21: a comply meter tagged with anything but the approved low-cardinality keys never exists. */
    @Test
    @Tag("OBS-29")
    void OBS29_aComplyMeterWithAnUnapprovedTagKeyIsNeverRegistered() {
        MeterRegistry registry = new SimpleMeterRegistry();
        registry.config().meterFilter(new ComplyMeterTagGuard());

        registry.counter("comply.normalization.runs", "source_id", "nist", "status", "succeeded", "reason", "none")
                .increment();
        registry.counter("comply.normalization.runs", "source_id", "nist", "artifact_hash", "sha256:ab12").increment();
        registry.counter("comply.normalization.units", "source_id", "nist", "kind", "CONTROL", "error", "none")
                .increment();
        registry.counter("http.server.requests", "uri", "/v1/me").increment();

        assertThat(registry.get("comply.normalization.runs")
                .tags("source_id", "nist", "status", "succeeded", "reason", "none").counter().count()).isEqualTo(1.0);
        assertThat(registry.find("comply.normalization.runs").tagKeys("artifact_hash").meters()).isEmpty();
        assertThat(registry.get("comply.normalization.units").tag("kind", "CONTROL").counter().count())
                .isEqualTo(1.0);
        assertThat(registry.get("http.server.requests").counter().count())
                .as("only comply.* meters are guarded").isEqualTo(1.0);
    }
}
