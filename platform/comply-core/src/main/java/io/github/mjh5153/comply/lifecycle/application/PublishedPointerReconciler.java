package io.github.mjh5153.comply.lifecycle.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.PublicationLedger;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import java.util.Objects;
import java.util.Optional;

/** Reports when current_published has drifted from the publication record (decision 12); writes nothing. */
@Implements({"INV-13", "AC-12"})
public final class PublishedPointerReconciler {
    private final PublicationLedger ledger;

    public PublishedPointerReconciler(PublicationLedger ledger) {
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    public Optional<Drift> check() {
        Optional<PublishedPointer> actual = ledger.pointer();
        Optional<PublishedPointer> expected = ledger.latestPublishedStatus();
        if (!actual.equals(expected)) {
            return Optional.of(new Drift(actual, expected, "pointer differs from the latest PUBLISHED status"));
        }
        Optional<PublishedPointer> audited = ledger.latestPublishAudit();
        if (!expected.equals(audited)) {
            return Optional.of(new Drift(expected, audited,
                    "latest PUBLISHED status differs from the latest catalog.publish audit event"));
        }
        return Optional.empty();
    }

    public record Drift(Optional<PublishedPointer> actual, Optional<PublishedPointer> expected, String reason) {
        public Drift {
            Objects.requireNonNull(actual, "actual");
            Objects.requireNonNull(expected, "expected");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
