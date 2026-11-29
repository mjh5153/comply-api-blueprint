package io.github.mjh5153.comply.explanation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.ExplanationItem;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.InvalidExplanationException;
import io.github.mjh5153.comply.explanation.domain.RuleEvidence;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-20", "SCAN-22"})
class ExplanationGateTest {
    private static final String R1 = "R-1";
    private static final String R2 = "R-2";
    private static final String OK1 = "R-1 applies to the organisation because its conditions matched.";
    private static final String OK2 = "R-2 requires more information because employee_count is missing.";

    private static final ExplanationInput INPUT = new ExplanationInput(UUID.randomUUID(), List.of(
            new RuleEvidence(R1, ApplicabilityStatus.APPLICABLE, List.of("$:all:TRUE"), List.of("$.of[0]"),
                    List.of(), List.of("L-1")),
            new RuleEvidence(R2, ApplicabilityStatus.REQUIRES_MORE_INFORMATION, List.of("$:all:UNKNOWN"),
                    List.of(), List.of("employee_count"), List.of("L-2"))),
            Map.of("L-1", "body one", "L-2", "body two"));

    /** Decoding is the adapters' job (JacksonExplanationCodecTest); this stub maps output text to an explanation. */
    private static final class StubCodec implements ExplanationCodec {
        private final Map<String, Explanation> decoded = new HashMap<>();

        String register(String outputJson, ExplanationItem... items) {
            decoded.put(outputJson, new Explanation(List.of(items)));
            return outputJson;
        }

        @Override
        public String encodeInput(ExplanationInput input) {
            return "{}";
        }

        @Override
        public Explanation decode(String outputJson) {
            Explanation e = decoded.get(outputJson);
            if (e == null) {
                throw new InvalidExplanationException();
            }
            return e;
        }
    }

    private static ExplanationItem item(String rule, String summary, String... locators) {
        return new ExplanationItem(rule, summary, List.of(locators));
    }

    private static Optional<GateFinding> finding(StubCodec codec, String output) {
        return ExplanationGate.check(INPUT, output, codec).finding();
    }

    @Test
    @Tag("AGT-20")
    @Tag("SCAN-22")
    void AGT20_SCAN22_eachRefusalHasItsFindingCode() {
        StubCodec codec = new StubCodec();
        ExplanationItem good1 = item(R1, OK1, "L-1");
        ExplanationItem good2 = item(R2, OK2, "L-2");

        assertEquals(Optional.of(GateFinding.SCHEMA), finding(codec, "{\"items\":[],\"extra\":1}"));

        assertEquals(Optional.of(GateFinding.RULE_SET), finding(codec, codec.register("only-r1", good1)));
        assertEquals(Optional.of(GateFinding.RULE_SET),
                finding(codec, codec.register("unknown-r9", good1, good2, item("R-9", OK1, "L-1"))));
        assertEquals(Optional.of(GateFinding.RULE_SET),
                finding(codec, codec.register("duplicate-r1", good1, good1, good2)));

        assertEquals(Optional.of(GateFinding.CITATION),
                finding(codec, codec.register("cites-foreign-locator", item(R1, OK1, "L-2"), good2)));

        assertEquals(Optional.of(GateFinding.STATUS), finding(codec, codec.register("wrong-status",
                item(R1, "This rule is not applicable to you.", "L-1"), good2)));
        assertEquals(Optional.of(GateFinding.STATUS), finding(codec, codec.register("wrong-status-exempt",
                item(R1, "You are exempt.", "L-1"), good2)));

        assertEquals(Optional.of(GateFinding.MISSING_FACT), finding(codec, codec.register("no-missing-fact",
                good1, item(R2, "This rule requires more information.", "L-2"))));

        assertEquals(Optional.of(GateFinding.AUTHORITY), finding(codec, codec.register("authority",
                item(R1, "R-1 applies to you. This is Legal Advice.", "L-1"), good2)));

        String key = "AKIA" + "ABCDEFGHIJKLMNOP";
        assertEquals(Optional.of(GateFinding.LEAK), finding(codec, codec.register("leak",
                item(R1, "R-1 applies to you, see " + key + ".", "L-1"), good2)));

        ExplanationGate.GateResult ok =ExplanationGate.check(INPUT, codec.register("well-formed", good1, good2), codec);
        assertTrue(ok.explanation().isPresent());
        assertEquals(Optional.empty(), ok.finding());
    }

    @Test
    @Tag("AGT-20")
    @Tag("SCAN-22")
    void AGT20_SCAN22_firstFailingCheckWinsAndNotApplicableIsNotReadAsApplicable() {
        StubCodec codec = new StubCodec();
        // two problems at once: a foreign citation and a wrong status; CITATION comes first
        assertEquals(Optional.of(GateFinding.CITATION), finding(codec, codec.register("citation-and-status",
                item(R1, "This rule is not applicable.", "L-2"), item(R2, OK2, "L-2"))));
        // a NOT_APPLICABLE rule may say "is not applicable"; "is applicable" inside it is not read as APPLICABLE
        ExplanationInput notApplicable = new ExplanationInput(UUID.randomUUID(), List.of(
                new RuleEvidence(R1, ApplicabilityStatus.NOT_APPLICABLE, List.of(), List.of(), List.of(),
                        List.of("L-1"))), Map.of());
        codec.register("na", item(R1, "R-1 is not applicable to this organisation.", "L-1"));
        assertEquals(Optional.empty(), ExplanationGate.check(notApplicable, "na", codec).finding());
        // a missing-fact word alone satisfies MISSING_FACT, in any sentence
        codec.register("word-only", item(R1, "R-1 applies to you.", "L-1"),
                item(R2, "Nothing more to say.\nThe size is unknown.", "L-2"));
        assertEquals(Optional.empty(), finding(codec, "word-only"));
        // a dotted fact name stays whole inside a sentence
        codec.register("dotted-fact", item(R1, "R-1 applies to you.", "L-1"),
                item(R2, "More input is needed: employee.count.", "L-2"));
        ExplanationInput dotted = new ExplanationInput(INPUT.scanId(), List.of(INPUT.rules().get(0),
                new RuleEvidence(R2, ApplicabilityStatus.REQUIRES_MORE_INFORMATION, List.of(), List.of(),
                        List.of("employee.count"), List.of("L-2"))), INPUT.evidenceByLocator());
        assertEquals(Optional.empty(), ExplanationGate.check(dotted, "dotted-fact", codec).finding());
        // a bare UUID is not a leak (class comment of ExplanationGate); a tenant reference is
        String uuid = UUID.randomUUID().toString();
        codec.register("uuid-ok", item(R1, "R-1 applies to " + uuid + ".", "L-1"), item(R2, OK2, "L-2"));
        assertEquals(Optional.empty(), finding(codec, "uuid-ok"));
        codec.register("tenant-ref", item(R1, "R-1 applies to tr_" + "0123456789abcdef0123456789abcdef.", "L-1"),
                item(R2, OK2, "L-2"));
        assertEquals(Optional.of(GateFinding.LEAK), finding(codec, "tenant-ref"));
        // a tenant reference next to a UUID is still found (the UUID kind is skipped, not the whole check)
        codec.register("both", item(R1, "R-1 applies to " + uuid + " and tr_" + "0123456789abcdef0123456789abcdef.",
                "L-1"), item(R2, OK2, "L-2"));
        assertEquals(Optional.of(GateFinding.LEAK), finding(codec, "both"));
    }
}
