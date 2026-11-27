package io.github.mjh5153.comply.inference.domain;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import java.util.Objects;

/** A PASS carries no findings; a FAIL carries at least one (AGT-16, AGT-18). */
@Implements({"AGT-16", "AGT-18"})
public record VerifierVerdict(Outcome outcome, List<VerifierFinding> findings) {
    public enum Outcome { PASS, FAIL }

    public VerifierVerdict {
        Objects.requireNonNull(outcome, "outcome");
        findings = List.copyOf(findings);
        if ((outcome == Outcome.FAIL) == findings.isEmpty()) {
            throw new IllegalArgumentException("FAIL needs findings and PASS has none");
        }
    }

    public boolean passed() {
        return outcome == Outcome.PASS;
    }
}
