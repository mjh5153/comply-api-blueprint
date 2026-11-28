package io.github.mjh5153.comply.adapters.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.inference.domain.StageInput;
import io.github.mjh5153.comply.inference.domain.VerifierCode;
import io.github.mjh5153.comply.inference.domain.VerifierFinding;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactType;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.rules.domain.PredicateTypeCheck;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-06", "AGT-14", "AGT-18", "AGT-23", "AGT-24", "NORM-11"})
class JacksonStageCodecTest {
    final JacksonStageCodec codec = new JacksonStageCodec();

    static final String PROPOSAL = "{\"schemaVersion\":\"rule-proposal/1\",\"operation\":\"stage_rule_proposal\","
            + "\"unitLocator\":\"ecfr:45/164.104\",\"predicate\":{\"schemaVersion\":\"predicate/1\",\"root\":"
            + "{\"op\":\"all\",\"of\":[{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true},"
            + "{\"op\":\"exception\",\"locator\":\"ecfr:45/164.104(b)\",\"unless\":{\"op\":\"fact.atLeast\","
            + "\"fact\":\"hipaa.workforce_size\",\"min\":50}}]}},\"requiredFacts\":[\"hipaa.covered_entity\","
            + "\"hipaa.workforce_size\"],\"ambiguities\":[],\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"HIGH\"},"
            + "\"supportingLocators\":[\"ecfr:45/164.104\"]}";

    @Test
    @Tag("FR-06")
    @Tag("AGT-14")
    void FR06_AGT14_aPredicateRoundTripsThroughPredicateOne() {
        RuleProposal p = codec.decodeProposal(PROPOSAL);
        assertThat(p.predicate()).isInstanceOf(Predicate.All.class);
        assertThat(codec.decodeProposal(codec.encodeProposal(p))).isEqualTo(p);
        assertThat(codec.decodePredicate(codec.encodePredicate(p.predicate()))).isEqualTo(p.predicate());
        assertThat(codec.encodeProposal(p)).isEqualTo(codec.encodeProposal(codec.decodeProposal(codec.encodeProposal(p))));
    }

    @Test
    @Tag("AGT-18")
    void AGT18_aVerifierOutputCarryingAPredicateIsSchemaInvalid() {
        assertThat(codec.decodeVerdict("{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"PASS\",\"findings\":[]}")
                .passed()).isTrue();
        assertSchemaInvalid(() -> codec.decodeVerdict("{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"FAIL\","
                + "\"findings\":[{\"code\":\"LOGIC_ERROR\",\"locator\":\"ecfr:45/164.104\"}],"
                + "\"predicate\":{\"op\":\"fact.exists\",\"fact\":\"hipaa.covered_entity\"}}"));
        assertSchemaInvalid(() -> codec.decodeVerdict("{\"schemaVersion\":\"verifier-findings/1\",\"outcome\":\"PASS\","
                + "\"findings\":[{\"code\":\"LOGIC_ERROR\",\"locator\":\"ecfr:45/164.104\"}]}"));
    }

    @Test
    @Tag("AGT-23")
    void AGT23_everyStageSchemaRejectsExtraFieldsAndOversizeInput() {
        assertSchemaInvalid(() -> codec.decodeProposal(PROPOSAL.replace("\"ambiguities\":[]",
                "\"ambiguities\":[],\"reasoning\":\"x\"")));
        assertSchemaInvalid(() -> codec.decodeImpact("{\"schemaVersion\":\"change-impact/1\",\"units\":[],\"x\":1}"));
        assertSchemaInvalid(() -> codec.decodeProposal("not json"));
        assertSchemaInvalid(() -> codec.decodeProposal(PROPOSAL.replace("\"op\":\"all\"", "\"op\":\"xor\"")));
        EvidenceUnit huge = new EvidenceUnit("ecfr:45/164.104", null, "REQUIREMENT",
                "{\"text\":\"" + "a".repeat(70_000) + "\"}");
        assertThatThrownBy(() -> codec.encode(AgentStage.CHANGE_IMPACT,
                new StageInput.ImpactInput(List.of(huge), Map.of())))
                .isInstanceOf(FailClosed.class).extracting("reason").isEqualTo(FailReason.SIZE_EXCEEDED);
    }

    @Test
    @Tag("AGT-24")
    void AGT24_requiredFactsThatDoNotMatchThePredicateAreSchemaInvalid() {
        assertThat(codec.decodeProposal(PROPOSAL).requiredFacts())
                .containsExactly("hipaa.covered_entity", "hipaa.workforce_size");
        String both = "\"requiredFacts\":[\"hipaa.covered_entity\",\"hipaa.workforce_size\"]";
        assertThat(PROPOSAL).contains(both);
        assertSchemaInvalid(() -> codec.decodeProposal(PROPOSAL.replace(both,
                "\"requiredFacts\":[\"hipaa.covered_entity\"]")));
        assertSchemaInvalid(() -> codec.decodeProposal(PROPOSAL.replace(both,
                "\"requiredFacts\":[\"hipaa.covered_entity\",\"hipaa.workforce_size\",\"hipaa.extra_fact\"]")));
    }

    @Test
    @Tag("AGT-23")
    @Tag("NORM-11")
    void AGT23_NORM11_everyStageInputEncodesAgainstItsSchemaAndWithoutSelfAssessment() {
        EvidenceUnit unit = new EvidenceUnit("ecfr:45/164.104", "ecfr:45/164", "REQUIREMENT", "{\"text\":\"t\",\"n\":1.50}");
        EvidenceUnit definition = new EvidenceUnit("ecfr:45/164.103", null, "DEFINITION", "{\"text\":\"d\"}");
        RuleProposal proposal = codec.decodeProposal(PROPOSAL);

        String impact = codec.encode(AgentStage.CHANGE_IMPACT,
                new StageInput.ImpactInput(List.of(unit), Map.of("ecfr:45/164.104", "{\"text\":\"old\"}")));
        assertThat(impact).startsWith("{\"publishedBodies\":{\"ecfr:45/164.104\":{\"text\":\"old\"}},\"schemaVersion\":"
                + "\"impact-input/1\",\"units\":[{\"body\":{\"n\":1.5,\"text\":\"t\"},\"kind\":\"REQUIREMENT\"");

        String forProposal = codec.encode(AgentStage.RULE_PROPOSAL, new StageInput.ProposalInput(unit, List.of(definition),
                List.of(new FactDefinition("hipaa.covered_entity", FactType.BOOLEAN, List.of(), 1, false),
                        new FactDefinition("hipaa.entity_kind", FactType.ENUM, List.of("plan", "provider"), 1, false)),
                List.of(new VerifierFinding(VerifierCode.LOGIC_ERROR, "ecfr:45/164.104"))));
        assertThat(forProposal).contains("\"schemaVersion\":\"proposal-input/1\"").contains("\"allowedValues\":[\"plan\"");

        String forVerifier = codec.encode(AgentStage.VERIFIER,
                new StageInput.VerifierInput(proposal.forVerifier(), unit, List.of(definition)));
        assertThat(forVerifier).contains("\"schemaVersion\":\"verifier-input/1\"")
                .doesNotContain("ambiguities").doesNotContain("confidence").doesNotContain("\"operation\"");

        assertThatThrownBy(() -> codec.encode(AgentStage.CHANGE_IMPACT, new StageInput.ImpactInput(
                List.of(new EvidenceUnit("ecfr:45/164.104", null, "REQUIREMENT", "{broken")), Map.of())))
                .isInstanceOf(FailClosed.class).extracting("reason").isEqualTo(FailReason.SOURCE_UNREADABLE);
    }

    @Test
    @Tag("FR-06")
    void FR06_numbersThatDifferOnlyInTrailingZerosAreTheSamePredicate() {
        String fifty = "{\"schemaVersion\":\"predicate/1\",\"root\":{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\","
                + "\"min\":50}}";
        Predicate a = codec.decodePredicate(fifty);
        assertThat(codec.decodePredicate(fifty.replace("\"min\":50", "\"min\":50.0"))).isEqualTo(a);
        assertThat(codec.decodePredicate(fifty.replace("\"min\":50", "\"min\":5E1"))).isEqualTo(a);
        assertThat(codec.encodePredicate(a)).contains("\"min\":50,");
        assertSchemaInvalid(() -> codec.decodePredicate(fifty.replace("\"min\":50", "\"min\":1E999999999")));
    }

    @Test
    @Tag("AGT-24")
    void AGT24_outputNestedBeyondTheParserBoundIsSchemaInvalidAndNeverAnError() {
        // the deepest legal predicate (16 levels of all/of, ending in a fact.in values array) still decodes
        String legal = "{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"plan\"]}";
        for (int i = 1; i < PredicateTypeCheck.MAX_DEPTH; i++) {
            legal = "{\"op\":\"all\",\"of\":[" + legal + "]}";
        }
        assertThat(codec.decodeProposal(proposalWith(legal, "hipaa.entity_type")).predicate())
                .isInstanceOf(Predicate.All.class);
        // 880 levels of not (about as deep as fits): under the 16384-byte gate, far over the parser bound
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 880; i++) {
            deep.append("{\"op\":\"not\",\"of\":");
        }
        deep.append("{\"op\":\"fact.exists\",\"fact\":\"hipaa.covered_entity\"}").append("}".repeat(880));
        String raw = proposalWith(deep.toString(), "hipaa.covered_entity");
        assertThat(raw.length()).isLessThan(16384).isGreaterThan(15000);
        // assertThatThrownBy catches any Throwable, so a StackOverflowError would fail the isInstanceOf check
        assertSchemaInvalid(() -> codec.decodeProposal(raw));
        assertSchemaInvalid(() -> codec.decodePredicate("{\"schemaVersion\":\"predicate/1\",\"root\":" + deep + "}"));
        assertThat(JacksonStageCodec.MAX_DECODE_NESTING).isEqualTo(64);
    }

    /** A rule-proposal/1 document with the given predicate root and required fact. */
    private static String proposalWith(String root, String fact) {
        return "{\"schemaVersion\":\"rule-proposal/1\",\"operation\":\"stage_rule_proposal\","
                + "\"unitLocator\":\"ecfr:45/164.104\",\"predicate\":{\"schemaVersion\":\"predicate/1\",\"root\":"
                + root + "},\"requiredFacts\":[\"" + fact + "\"],\"ambiguities\":[],"
                + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"HIGH\"},"
                + "\"supportingLocators\":[\"ecfr:45/164.104\"]}";
    }

    private static void assertSchemaInvalid(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(FailClosed.class).extracting("reason").isEqualTo(FailReason.SCHEMA_INVALID);
    }
}
