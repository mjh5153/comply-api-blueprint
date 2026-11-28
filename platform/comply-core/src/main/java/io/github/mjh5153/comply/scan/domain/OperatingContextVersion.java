package io.github.mjh5153.comply.scan.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** An immutable, tenant-owned set of fact assertions; a change is a new version that supersedes the old (DATA-13). */
@Implements({"DOM-02", "DATA-13"})
public record OperatingContextVersion(TenantId tenantId, UUID contextVersionId, UUID supersedes,
                                      List<FactAssertion> assertions, ContentHash contentHash, Instant createdAt) {
    public static final int MAX_ASSERTIONS = 200;

    public OperatingContextVersion {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(contextVersionId, "contextVersionId");
        Objects.requireNonNull(contentHash, "contentHash");
        Objects.requireNonNull(createdAt, "createdAt");
        createdAt = createdAt.truncatedTo(ChronoUnit.MICROS);
        assertions = List.copyOf(assertions);
        if (assertions.size() > MAX_ASSERTIONS) {
            throw new IllegalArgumentException("a context holds at most " + MAX_ASSERTIONS + " assertions");
        }
        if (assertions.stream().map(FactAssertion::factId).distinct().count() != assertions.size()) {
            throw new IllegalArgumentException("a fact is asserted once per context");
        }
        if (!hashOf(assertions).equals(contentHash)) {
            throw new IllegalArgumentException("contentHash does not match the assertions");
        }
    }

    /** The assertions as the evaluator reads them, keyed by fact id in assertion order. */
    public Map<String, FactValue> facts() {
        Map<String, FactValue> facts = new LinkedHashMap<>();
        for (FactAssertion assertion : assertions) {
            facts.put(assertion.factId(), assertion.value());
        }
        return java.util.Collections.unmodifiableMap(facts);
    }

    /**
     * SHA-256 of one canonical line per assertion, sorted by fact id. receivedAt and late are left out so a
     * resubmission of the same statements hashes the same.
     */
    public static ContentHash hashOf(List<FactAssertion> assertions) {
        StringBuilder text = new StringBuilder();
        assertions.stream().sorted(Comparator.comparing(FactAssertion::factId)).forEach(a -> text
                .append(ScanText.escaped(a.factId())).append('|')
                .append(a.factVersion()).append('|')
                .append(a.subject()).append('|')
                .append(a.state()).append('|')
                .append(a.canonicalValue()).append('|')
                .append(a.source().name()).append('|')
                .append(a.method().name()).append('|')
                .append(a.observedAt()).append('|')
                .append(a.verification().name()).append('|')
                .append(ScanText.escaped(a.verifierRef())).append('|')
                .append(ScanText.escaped(a.evidenceRef())).append('\n'));
        return ContentHash.of(text.toString().getBytes(StandardCharsets.UTF_8));
    }
}
