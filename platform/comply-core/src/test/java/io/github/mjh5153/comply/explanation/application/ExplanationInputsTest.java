package io.github.mjh5153.comply.explanation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.RuleEvidence;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.Kleene;
import io.github.mjh5153.comply.rules.domain.ReviewStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-19"})
class ExplanationInputsTest {
    private static final Instant NOW = Instant.parse("2026-11-01T00:00:00Z");
    private static final ContentHash HASH = ContentHash.of("x".getBytes(StandardCharsets.UTF_8));
    private static final TenantId TENANT = TenantId.of("11111111-2222-3333-4444-555555555555");
    private static final UUID SCAN = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final UUID RULE_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID RULE_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    /** Renders the whole input, so anything the input holds shows up in the text. */
    private static final ExplanationCodec RENDER = new ExplanationCodec() {
        @Override
        public String encodeInput(ExplanationInput input) {
            return input.scanId() + " " + input.rules() + " " + input.evidenceByLocator();
        }

        @Override
        public Explanation decode(String outputJson) {
            throw new UnsupportedOperationException();
        }
    };

    private static RuleOutcome outcome(UUID id, ApplicabilityStatus status, List<String> missing,
                                       List<String> locators) {
        TraceNode trace = new TraceNode("$", "all", Kleene.TRUE, List.of("secret.fact.read"), List.of());
        return new RuleOutcome(id, HASH, status, Kleene.TRUE, ReviewStatus.NOT_REQUIRED, trace,
                List.of("$.of[0]"), List.of("$.of[1]"), List.of("fact.used.by.rule"), missing, locators, NOW, "e1");
    }

    private static ScanResult result() {
        return new ScanResult(TENANT, SCAN, List.of(
                outcome(RULE_B, ApplicabilityStatus.REQUIRES_MORE_INFORMATION, List.of("employee_count"),
                        List.of("L-2")),
                outcome(RULE_A, ApplicabilityStatus.APPLICABLE, List.of(), List.of("L-1"))),
                HASH, HASH, "e1", NOW);
    }

    @Test
    @Tag("AGT-19")
    void AGT19_inputHoldsOnlyResultAndEvidence() {
        TreeMap<String, String> bodies = new TreeMap<>();
        bodies.put("L-1", "clause one");
        bodies.put("L-2", "clause two");
        bodies.put("L-3", "clause three, cited by nobody");
        EvidenceBundle bundle = EvidenceBundle.of(CatalogVersionId.of("catalog_2026_11_01_1"),
                List.of(RULE_A, RULE_B), bodies, NOW);

        ExplanationInput input = ExplanationInputs.build(result(), Optional.of(bundle));

        assertEquals(SCAN, input.scanId());
        assertEquals(List.of(RULE_A.toString(), RULE_B.toString()),
                input.rules().stream().map(RuleEvidence::ruleId).toList());
        assertEquals(List.of("L-1", "L-2"), List.copyOf(input.evidenceByLocator().keySet()));
        assertEquals("clause one", input.evidenceByLocator().get("L-1"));
        assertEquals(List.of("employee_count"), input.rules().get(1).missingFacts());
        assertEquals(ApplicabilityStatus.APPLICABLE, input.rules().get(0).status());

        String encoded = RENDER.encodeInput(input);
        assertFalse(encoded.contains("11111111-2222-3333-4444-555555555555"), "tenant id");
        assertFalse(encoded.contains("catalog_2026_11_01_1"), "catalog version id");
        assertFalse(encoded.contains("fact.used.by.rule"), "facts used");
        assertFalse(encoded.contains("secret.fact.read"), "facts read by the trace");
        assertFalse(encoded.contains("clause three"), "an uncited clause");
        assertTrue(encoded.contains("employee_count"));
    }

    @Test
    @Tag("AGT-19")
    void AGT19_withoutABundleTheEvidenceIsEmptyAndTheInputStillBuilds() {
        ExplanationInput input = ExplanationInputs.build(result(), Optional.empty());
        assertEquals(2, input.rules().size());
        assertTrue(input.evidenceByLocator().isEmpty());
    }
}
