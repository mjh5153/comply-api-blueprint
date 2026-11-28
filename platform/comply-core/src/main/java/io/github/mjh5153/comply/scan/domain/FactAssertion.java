package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One organization-supplied statement about an operating fact (CTX-04): the fact definition and version it answers,
 * the subject it is about, its value or an explicit UNKNOWN/ABSENT, where it came from and how it is verified. The
 * evidence is a URI-shaped id, never a body (CTX-05). Observed and received times stay separate (DEC-TIME).
 */
@Implements({"CTX-04", "CTX-05"})
public record FactAssertion(String factId, int factVersion, String subject, FactValue value, AssertionSource source,
                            AssertionMethod method, Instant observedAt, Instant receivedAt,
                            VerificationStatus verification, String verifierRef, String evidenceRef, boolean late) {
    public static final int MAX_STRING_VALUE = 256;
    public static final int MAX_NUMBER_DIGITS = 38;

    private static final Pattern SUBJECT = Pattern.compile("^[a-z][a-z0-9_.:-]{0,127}$");
    private static final Pattern EVIDENCE = Pattern.compile("^[a-z][a-z0-9+.-]*:[^\\s\\p{Cc}\\p{Z}\\p{Cs}]{1,500}$");

    public FactAssertion {
        if (factId == null || factId.isBlank() || factId.length() > 128) {
            throw new IllegalArgumentException("factId must name a fact definition");
        }
        ScanText.line(factId, 128, "factId");
        if (factVersion < 1) {
            throw new IllegalArgumentException("factVersion must be at least 1");
        }
        if (subject == null || !SUBJECT.matcher(subject).matches()) {
            throw new IllegalArgumentException("subject is not a valid subject id");
        }
        value = canonical(value);
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(verification, "verification");
        observedAt = ScanText.observed(observedAt, "observedAt").truncatedTo(ChronoUnit.MICROS);
        receivedAt = ScanText.observed(receivedAt, "receivedAt").truncatedTo(ChronoUnit.MICROS);
        if (verifierRef != null) {
            ScanText.line(verifierRef, 128, "verifierRef");
        }
        if (evidenceRef != null && !EVIDENCE.matcher(evidenceRef).matches()) {
            throw new IllegalArgumentException("evidenceRef must be a URI-shaped id, not a body");
        }
    }

    /** The value as stored: one representation per number and no text the database cannot hold. */
    static FactValue canonical(FactValue value) {
        if (value == null) {
            throw new IllegalArgumentException("value is required");
        }
        if (!(value instanceof FactValue.Known known)) {
            return value;
        }
        Object raw = known.value();
        if (raw instanceof String text) {
            if (text.length() > MAX_STRING_VALUE) {
                throw new IllegalArgumentException("a string value has at most " + MAX_STRING_VALUE + " characters");
            }
            ScanText.storable(text, "value");
            return value;
        }
        if (raw instanceof BigDecimal number) {
            if (Math.abs((long) number.scale()) > MAX_NUMBER_DIGITS || number.precision() > MAX_NUMBER_DIGITS) {
                throw new IllegalArgumentException("a number value has at most " + MAX_NUMBER_DIGITS + " digits");
            }
            BigDecimal stripped = number.signum() == 0 ? BigDecimal.ZERO : number.stripTrailingZeros();
            if (stripped.scale() < 0) {
                stripped = stripped.setScale(0);
            }
            return FactValue.known(stripped);
        }
        return value;
    }

    /** The value member of the canonical hash line: a type tag and the escaped text, or empty. */
    String canonicalValue() {
        if (value instanceof FactValue.Known known) {
            Object raw = known.value();
            if (raw instanceof Boolean flag) {
                return "b:" + flag;
            }
            if (raw instanceof BigDecimal number) {
                return "n:" + number.toPlainString();
            }
            return "s:" + ScanText.escaped((String) raw);
        }
        return "";
    }

    String state() {
        if (value instanceof FactValue.Known) {
            return "KNOWN";
        }
        return value instanceof FactValue.Unknown ? "UNKNOWN" : "ABSENT";
    }
}
