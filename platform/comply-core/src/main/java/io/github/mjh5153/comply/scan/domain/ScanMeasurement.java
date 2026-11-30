package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** What one scan cost and how long it took, built when the worker moves it to a terminal state (FR-14, OBS-16). */
@Implements({"FR-14", "OBS-16"})
public record ScanMeasurement(TenantId tenantId, UUID scanId, ScanState outcome, Duration acceptToTerminal,
                              int retries, Optional<Duration> catalogAge, long billableTokens, long costMicros,
                              boolean overBudget) {
    public ScanMeasurement {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(scanId, "scanId");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(acceptToTerminal, "acceptToTerminal");
        Objects.requireNonNull(catalogAge, "catalogAge");
        if (!outcome.terminal()) {
            throw new IllegalArgumentException("not a terminal outcome: " + outcome);
        }
    }

    public static ScanMeasurement of(Scan terminal, Instant terminalAt, int deliveryAttempt,
                                     Optional<Instant> catalogPublishedAt, long billableTokens, ScanCostPolicy cost) {
        if (deliveryAttempt < 1) {
            throw new IllegalArgumentException("deliveryAttempt starts at 1");
        }
        Duration took = nonNegative(Duration.between(terminal.acceptedAt(), terminalAt));
        Optional<Duration> age = catalogPublishedAt.map(p -> nonNegative(Duration.between(p, terminal.acceptedAt())));
        long micros = cost.model().scanCostMicros(took, billableTokens);
        return new ScanMeasurement(terminal.tenantId(), terminal.scanId(), terminal.status(), took,
                deliveryAttempt - 1, age, billableTokens, micros, micros > cost.budgetMicros());
    }

    private static Duration nonNegative(Duration d) {
        return d.isNegative() ? Duration.ZERO : d;
    }
}
