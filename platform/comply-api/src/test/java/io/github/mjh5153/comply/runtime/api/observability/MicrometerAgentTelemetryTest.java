package io.github.mjh5153.comply.runtime.api.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.RunOutcome;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RGW-API-10"})
class MicrometerAgentTelemetryTest {
    @Test
    @Tag("RGW-API-10")
    void RGWAPI10_eachOutcomeHasItsOwnRunsCounterTag() {
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        MicrometerAgentTelemetry telemetry = new MicrometerAgentTelemetry(ObservationRegistry.NOOP, meters);

        telemetry.runEnded(RunOutcome.PROPOSED, null);
        telemetry.runEnded(RunOutcome.NO_PROPOSALS, null);
        telemetry.runEnded(RunOutcome.FAILED_CLOSED, FailReason.MODEL_ERROR);

        assertThat(meters.get("comply.agent.runs").tags("outcome", "staged", "reason", "none").counter().count())
                .isEqualTo(1.0);
        assertThat(meters.get("comply.agent.runs").tags("outcome", "staged_empty", "reason", "none").counter()
                .count()).isEqualTo(1.0);
        assertThat(meters.get("comply.agent.runs").tags("outcome", "failed_closed", "reason", "model_error")
                .counter().count()).isEqualTo(1.0);
    }
}
