package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CostModel;
import java.util.Objects;

/** The cost model and the per-scan budget a measurement is judged against (OBS-16, OBS-24). */
@Implements({"OBS-16", "OBS-24"})
public record ScanCostPolicy(CostModel model, long budgetMicros) {
    public ScanCostPolicy {
        Objects.requireNonNull(model, "model");
        if (budgetMicros < 0) {
            throw new IllegalArgumentException("budgetMicros must not be negative");
        }
    }

    public static ScanCostPolicy free() {
        return new ScanCostPolicy(new CostModel(0, 0, 0), Long.MAX_VALUE);
    }
}
