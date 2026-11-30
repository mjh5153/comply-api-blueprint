package io.github.mjh5153.comply.scan.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.PublicationLedger;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The daily derived-state check reports pointer agreement and catalog age per source, and writes nothing (DATA-42). */
@Implements({"DATA-42"})
class DerivedStateCheckTest {
    static final Instant NOW = Instant.parse("2026-11-29T03:47:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final PublishedPointer OLDER = new PublishedPointer(CatalogVersionId.of("catalog_2026_11_01_1"),
            RulesetVersionId.of("ruleset_2026_11_01_1"));
    static final PublishedPointer NEWER = new PublishedPointer(CatalogVersionId.of("catalog_2026_11_02_1"),
            RulesetVersionId.of("ruleset_2026_11_02_1"));

    final FakeLedger ledger = new FakeLedger();

    @Test
    @Tag("DATA-42")
    void DATA42_agreementAndCatalogAgePerSourceAreReportedAndNothingIsWritten() {
        ledger.pointer = Optional.of(OLDER);
        ledger.status = Optional.of(OLDER);
        ledger.audit = Optional.of(OLDER);
        Map<String, Optional<Instant>> last = new TreeMap<>();
        last.put("hhs-hipaa", Optional.of(NOW.minusSeconds(3600)));
        last.put("nist-sp800-53", Optional.empty());

        DerivedStateCheck.Report report = new DerivedStateCheck(new PublishedPointerReconciler(ledger),
                () -> last, CLOCK).run();

        assertThat(report.drifted()).isFalse();
        assertThat(report.pointerDrift()).isEmpty();
        assertThat(report.catalogAgeSeconds()).containsExactly(
                entry("hhs-hipaa", Optional.of(3600L)), entry("nist-sp800-53", Optional.empty()));
        assertThat(report.checkedAt()).isEqualTo(NOW);
        assertThat(ledger.writes).isZero();
    }

    @Test
    @Tag("DATA-42")
    void DATA42_aPointerThatDiffersFromTheLatestPublishedStatusIsDrift() {
        ledger.pointer = Optional.of(OLDER);
        ledger.status = Optional.of(NEWER);
        ledger.audit = Optional.of(NEWER);

        DerivedStateCheck.Report report = new DerivedStateCheck(new PublishedPointerReconciler(ledger),
                Map::of, CLOCK).run();

        assertThat(report.drifted()).isTrue();
        assertThat(report.pointerDrift().orElseThrow().reason())
                .isEqualTo("pointer differs from the latest PUBLISHED status");
        assertThat(report.catalogAgeSeconds()).isEmpty();
    }

    @Test
    @Tag("DATA-42")
    void DATA42_aSuccessInTheFutureIsAgeZeroNotNegative() {
        DerivedStateCheck.Report report = new DerivedStateCheck(new PublishedPointerReconciler(ledger),
                () -> Map.of("hhs-hipaa", Optional.of(NOW.plusSeconds(5))), CLOCK).run();
        assertThat(report.catalogAgeSeconds()).containsExactly(entry("hhs-hipaa", Optional.of(0L)));
    }

    static final class FakeLedger implements PublicationLedger {
        Optional<PublishedPointer> pointer = Optional.empty();
        Optional<PublishedPointer> status = Optional.empty();
        Optional<PublishedPointer> audit = Optional.empty();
        int writes;

        @Override
        public Optional<PublishedPointer> pointer() {
            return pointer;
        }

        @Override
        public Optional<PublishedPointer> latestPublishedStatus() {
            return status;
        }

        @Override
        public Optional<PublishedPointer> latestPublishAudit() {
            return audit;
        }
    }
}
