package io.github.mjh5153.comply.scan.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-14", "OBS-16"})
class ScanMeasurementTest {
    static final TenantId TENANT = TenantId.of("8d3c1f6e-2b4a-4e8f-9c7d-1a2b3c4d5e6f");
    static final Instant ACCEPTED = Instant.parse("2026-11-29T10:00:00Z");
    static final ScanCostPolicy COST = new ScanCostPolicy(new CostModel(300, 2500, 30), 100);
    static final CatalogVersionId CATALOG = CatalogVersionId.of("catalog_2026_11_28_1");

    /** A scan accepted at ACCEPTED and walked through the legal moves to {@code end}. */
    static Scan scan(ScanState... path) {
        Scan scan = Scan.accepted(TENANT, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, null, null),
                ContentHash.of("fingerprint".getBytes(StandardCharsets.UTF_8)), ScanOptions.none().hash(), ACCEPTED);
        for (ScanState next : path) {
            scan = scan.moveTo(next, ACCEPTED);
        }
        return scan;
    }

    static Scan completed() {
        return scan(ScanState.QUEUED, ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE, ScanState.PERSISTING,
                ScanState.COMPLETED);
    }

    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aCompletedScanIsMeasuredFromAcceptanceWithRetriesCatalogAgeAndCost() {
        ScanMeasurement m = ScanMeasurement.of(completed(), ACCEPTED.plusMillis(1800), 3,
                Optional.of(ACCEPTED.minus(Duration.ofHours(5))), 0, COST);
        assertThat(m.outcome()).isEqualTo(ScanState.COMPLETED);
        assertThat(m.acceptToTerminal()).isEqualTo(Duration.ofMillis(1800));
        assertThat(m.retries()).isEqualTo(2);
        assertThat(m.catalogAge()).contains(Duration.ofHours(5));
        assertThat(m.billableTokens()).isZero();
        assertThat(m.costMicros()).isEqualTo(54);
        assertThat(m.overBudget()).isFalse();
        assertThat(m.tenantId()).isEqualTo(TENANT);
    }

    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aScanOverTheBudgetIsFlaggedAndAnUnknownCatalogAgeIsEmpty() {
        ScanMeasurement m = ScanMeasurement.of(scan(ScanState.EXPIRED), ACCEPTED.plusSeconds(4), 1,
                Optional.empty(), 0, COST);
        assertThat(m.costMicros()).isEqualTo(120);
        assertThat(m.overBudget()).isTrue();
        assertThat(m.catalogAge()).isEmpty();
        assertThat(m.retries()).isZero();
        assertThat(m.outcome()).isEqualTo(ScanState.EXPIRED);
    }

    @Test
    @Tag("FR-14")
    void FR14_onlyTerminalOutcomesAreMeasuredAttemptsStartAtOneAndSkewIsClampedToZero() {
        assertThatThrownBy(() -> ScanMeasurement.of(scan(ScanState.QUEUED, ScanState.EVALUATING), ACCEPTED, 1,
                Optional.empty(), 0, COST)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ScanMeasurement.of(completed(), ACCEPTED, 0, Optional.empty(), 0, COST))
                .isInstanceOf(IllegalArgumentException.class);
        ScanMeasurement skewed = ScanMeasurement.of(completed(), ACCEPTED.minusSeconds(1), 1,
                Optional.of(ACCEPTED.plusSeconds(10)), 0, COST);
        assertThat(skewed.acceptToTerminal()).isEqualTo(Duration.ZERO);
        assertThat(skewed.catalogAge()).contains(Duration.ZERO);
    }
}
