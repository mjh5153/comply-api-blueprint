package io.github.mjh5153.comply.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"OBS-16"})
class CostModelTest {
    @Test
    @Tag("OBS-16")
    void OBS16_scanCostIsRuntimeTimesRatePlusTokensTimesOutputRate() {
        CostModel model = new CostModel(300, 2500, 30);
        assertThat(model.scanCostMicros(Duration.ofMillis(2500), 0)).isEqualTo(75);
        assertThat(model.scanCostMicros(Duration.ofSeconds(2), 1000)).isEqualTo(60 + 2500);
        assertThat(model.scanCostMicros(Duration.ZERO, 0)).isZero();
        assertThat(new CostModel(300, 2500).costMicros(1000, 1000)).isEqualTo(2800);
        assertThat(new CostModel(300, 2500).runtimeMicrosPerSecond()).isZero();
        assertThatThrownBy(() -> new CostModel(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CostModel(0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
