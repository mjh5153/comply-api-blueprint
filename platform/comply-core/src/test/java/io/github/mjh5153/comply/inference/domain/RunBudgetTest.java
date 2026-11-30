package io.github.mjh5153.comply.inference.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CostModel;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"INV-19"})
class RunBudgetTest {
    @Test
    @Tag("INV-19")
    void INV19_eachLimitYieldsItsOwnReason() {
        RunBudget b = RunBudget.DEFAULT;
        assertThat(b.exceeded(25, 80, 400_000, Duration.ofSeconds(120), 2_000_000)).isEmpty();
        assertThat(b.exceeded(26, 0, 0, Duration.ZERO, 0)).contains(FailReason.BUDGET_UNITS);
        assertThat(b.exceeded(0, 81, 0, Duration.ZERO, 0)).contains(FailReason.BUDGET_CALLS);
        assertThat(b.exceeded(0, 0, 400_001, Duration.ZERO, 0)).contains(FailReason.BUDGET_TOKENS);
        assertThat(b.exceeded(0, 0, 0, Duration.ofSeconds(121), 0)).contains(FailReason.BUDGET_TIME);
        assertThat(b.exceeded(0, 0, 0, Duration.ZERO, 2_000_001)).contains(FailReason.BUDGET_COST);
        assertThat(new CostModel(300, 2500).costMicros(1000, 1000)).isEqualTo(2800);
        assertThat(new CostModel(300, 2500).costMicros(999, 0)).isEqualTo(299);
    }
}
