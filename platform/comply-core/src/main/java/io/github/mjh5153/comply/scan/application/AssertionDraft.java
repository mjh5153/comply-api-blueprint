package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.scan.domain.AssertionMethod;
import io.github.mjh5153.comply.scan.domain.AssertionSource;
import io.github.mjh5153.comply.scan.domain.FactAssertion;
import io.github.mjh5153.comply.scan.domain.VerificationStatus;
import java.time.Instant;

/** A fact assertion as the tenant states it: the service adds receivedAt and late. */
@Implements({"DOM-02", "CTX-06"})
public record AssertionDraft(String factId, int factVersion, String subject, FactValue value, AssertionSource source,
                             AssertionMethod method, Instant observedAt, VerificationStatus verification,
                             String verifierRef, String evidenceRef) {
    /** Validates the tenant's text against the shared limits by building the assertion it would become. */
    public AssertionDraft {
        new FactAssertion(factId, factVersion, subject, value, source, method, observedAt, observedAt, verification,
                verifierRef, evidenceRef, false);
    }

    FactAssertion received(Instant receivedAt, boolean late) {
        return new FactAssertion(factId, factVersion, subject, value, source, method, observedAt, receivedAt,
                verification, verifierRef, evidenceRef, late);
    }
}
