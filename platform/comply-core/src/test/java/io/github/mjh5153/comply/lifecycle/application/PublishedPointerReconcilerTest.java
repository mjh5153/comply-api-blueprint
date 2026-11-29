package io.github.mjh5153.comply.lifecycle.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.PublishedPointerReconciler.Drift;
import io.github.mjh5153.comply.lifecycle.application.port.PublicationLedger;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The published pointer is checked against the publication record, and nothing is written (decision 12). */
@Implements({"INV-13"})
class PublishedPointerReconcilerTest {
    private static final PublishedPointer A = new PublishedPointer(CatalogVersionId.of("catalog_2026_11_01_1"),
            RulesetVersionId.of("ruleset_2026_11_01_1"));
    private static final PublishedPointer B = new PublishedPointer(CatalogVersionId.of("catalog_2026_11_02_1"),
            RulesetVersionId.of("ruleset_2026_11_02_1"));

    private static PublicationLedger ledger(Optional<PublishedPointer> pointer, Optional<PublishedPointer> status,
            Optional<PublishedPointer> audit) {
        return new PublicationLedger() {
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
        };
    }

    @Test
    @Tag("INV-13")
    void INV13_agreeingLedgerHasNoDrift() {
        assertThat(new PublishedPointerReconciler(ledger(Optional.of(B), Optional.of(B), Optional.of(B))).check())
                .isEmpty();
    }

    @Test
    @Tag("INV-13")
    void INV13_pointerBehindStatusIsDrift() {
        Optional<Drift> drift = new PublishedPointerReconciler(
                ledger(Optional.of(A), Optional.of(B), Optional.of(B))).check();

        assertThat(drift).isPresent();
        assertThat(drift.get().actual()).contains(A);
        assertThat(drift.get().expected()).contains(B);
        assertThat(drift.get().reason()).isEqualTo("pointer differs from the latest PUBLISHED status");
    }

    @Test
    @Tag("INV-13")
    void INV13_statusAndAuditDisagreeIsDrift() {
        Optional<Drift> drift = new PublishedPointerReconciler(
                ledger(Optional.of(B), Optional.of(B), Optional.of(A))).check();

        assertThat(drift).isPresent();
        assertThat(drift.get().reason())
                .isEqualTo("latest PUBLISHED status differs from the latest catalog.publish audit event");
    }

    @Test
    @Tag("INV-13")
    void INV13_nothingPublishedIsNoDrift() {
        assertThat(new PublishedPointerReconciler(
                ledger(Optional.empty(), Optional.empty(), Optional.empty())).check()).isEmpty();
    }
}
