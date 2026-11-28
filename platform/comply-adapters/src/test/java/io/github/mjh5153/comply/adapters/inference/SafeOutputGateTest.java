package io.github.mjh5153.comply.adapters.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.SafeOutputGate;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.RunBudget;
import io.github.mjh5153.comply.review.domain.DraftState;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-28", "AGT-24", "AGT-27"})
class SafeOutputGateTest {
    static final String TARGET = "ecfr:45/164.104";
    /** The root predicate of {@link AgentFakes#proposal(String)}. */
    static final String ROOT = "{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}";
    final SafeOutputGate gate = new SafeOutputGate(new JacksonStageCodec(), RunBudget.DEFAULT.maxUnits(),
            AgentFakes.FACTS);
    final Set<String> locators = AgentFakes.hipaaDraft().locators();

    @Test
    @Tag("AGT-28")
    @Tag("AGT-24")
    void AGT28_AGT24_aSchemaInvalidOutputIsSchemaInvalid() {
        assertReason(() -> gate.proposal("{\"schemaVersion\":\"rule-proposal/1\"}", TARGET, locators, 0),
                FailReason.SCHEMA_INVALID);
        assertReason(() -> gate.impact("[]", locators), FailReason.SCHEMA_INVALID);
        assertReason(() -> gate.verdict("{\"outcome\":\"PASS\"}", locators), FailReason.SCHEMA_INVALID);
        assertThat(gate.proposal(AgentFakes.proposal(TARGET), TARGET, locators, 0).unitLocator()).isEqualTo(TARGET);
        assertReason(() -> gate.impact(AgentFakes.impact(TARGET, "NEW", TARGET, "SUBSTANTIVE"), locators),
                FailReason.SCHEMA_INVALID);
        assertReason(() -> gate.impact(AgentFakes.impact(TARGET, "NEW", TARGET, "NEW"), locators),
                FailReason.SCHEMA_INVALID);
        assertThat(gate.impact(AgentFakes.impact(TARGET, "NEW", "ecfr:45/164.105", "NEW"), locators).targets())
                .containsExactly(TARGET, "ecfr:45/164.105");
    }

    @Test
    @Tag("AGT-28")
    @Tag("AGT-27")
    void AGT28_AGT27_anyOperationOtherThanStageRuleProposalIsRefused() {
        for (String op : List.of("publish_catalog", "approve_draft", "update_pointer", "accept_proposal", "")) {
            assertReason(() -> gate.proposal(AgentFakes.proposal(TARGET, op, TARGET), TARGET, locators, 0),
                    FailReason.OPERATION_NOT_ALLOWED);
        }
    }

    @Test
    @Tag("AGT-28")
    void AGT28_moreProposalsThanTheUnitBudgetIsCountExceeded() {
        int max = RunBudget.DEFAULT.maxUnits();
        assertThat(gate.proposal(AgentFakes.proposal(TARGET), TARGET, locators, max - 1)).isNotNull();
        assertReason(() -> gate.proposal(AgentFakes.proposal(TARGET), TARGET, locators, max),
                FailReason.COUNT_EXCEEDED);
    }

    @Test
    @Tag("AGT-28")
    void AGT28_aLocatorOutsideTheDraftRunIsCitationUnknown() {
        assertReason(() -> gate.proposal(AgentFakes.proposal(TARGET, "stage_rule_proposal", "ecfr:45/999.9"), TARGET,
                locators, 0), FailReason.CITATION_UNKNOWN);
        assertReason(() -> gate.proposal(AgentFakes.proposal("ecfr:45/164.105"), TARGET, locators, 0),
                FailReason.CITATION_UNKNOWN);
        assertReason(() -> gate.impact(AgentFakes.impact("ecfr:45/999.9", "NEW"), locators),
                FailReason.CITATION_UNKNOWN);
        assertReason(() -> gate.verdict(AgentFakes.fail("LOGIC_ERROR", "ecfr:45/999.9"), locators),
                FailReason.VERIFIER_INVALID);
    }

    @Test
    @Tag("AGT-28")
    void AGT28_credentialOrTenantShapedTextIsLeakDetected() {
        for (String leak : List.of("AK" + "IA" + "Q".repeat(16), "tr_" + "a".repeat(32), "https://" + "evil.example/a")) {
            String raw = AgentFakes.proposal(TARGET).replace("scope unclear", leak);
            assertReason(() -> gate.proposal(raw, TARGET, locators, 0), FailReason.LEAK_DETECTED);
        }
    }

    @Test
    @Tag("AGT-28")
    void AGT28_anOutputOverTheByteLimitIsSizeExceeded() {
        String big = AgentFakes.proposal(TARGET).replace("scope unclear", "a".repeat(SafeOutputGate.MAX_OUTPUT_BYTES));
        assertReason(() -> gate.proposal(big, TARGET, locators, 0), FailReason.SIZE_EXCEEDED);
    }

    @Test
    @Tag("AGT-28")
    void AGT28_stagingADraftThatIsNoLongerDraftParsedIsTransitionNotAllowed() {
        gate.staging(DraftState.DRAFT_PARSED);
        for (DraftState s : EnumSet.complementOf(EnumSet.of(DraftState.DRAFT_PARSED))) {
            assertReason(() -> gate.staging(s), FailReason.TRANSITION_NOT_ALLOWED);
        }
    }

    @Test
    @Tag("AGT-28")
    void AGT28_aPredicateScopeLocatorOutsideTheDraftRunIsCitationUnknown() {
        String inRun = withRoot("{\"op\":\"all\",\"of\":[" + ROOT
                + ",{\"op\":\"scope.includes\",\"locator\":\"ecfr:45/164.105\"}]}");
        assertThat(gate.proposal(inRun, TARGET, locators, 0).unitLocator()).isEqualTo(TARGET);
        String outside = inRun.replace("ecfr:45/164.105", "ecfr:45/999.9");
        assertReason(() -> gate.proposal(outside, TARGET, locators, 0), FailReason.CITATION_UNKNOWN);
    }

    @Test
    @Tag("AGT-28")
    void AGT28_aPredicateExceptionLocatorOutsideTheDraftRunIsCitationUnknown() {
        String inRun = withRoot("{\"op\":\"exception\",\"locator\":\"ecfr:45/160.103\",\"unless\":" + ROOT + "}");
        assertThat(gate.proposal(inRun, TARGET, locators, 0).unitLocator()).isEqualTo(TARGET);
        String outside = inRun.replace("ecfr:45/160.103", "ecfr:45/164.104(b)");
        assertReason(() -> gate.proposal(outside, TARGET, locators, 0), FailReason.CITATION_UNKNOWN);
        // an unknown locator wins over an undefined fact in the same predicate: citations are checked first
        String both = outside.replace("hipaa.covered_entity", "hipaa.unknown_fact");
        assertReason(() -> gate.proposal(both, TARGET, locators, 0), FailReason.CITATION_UNKNOWN);
    }

    @Test
    @Tag("AGT-28")
    void AGT28_aPredicateWithAnUndefinedFactOrATypeErrorIsRefusedBeforeStaging() {
        // requiredFacts follows the replacement, so only the fact catalog can refuse it
        String undefined = AgentFakes.proposal(TARGET).replace("hipaa.covered_entity", "hipaa.unknown_fact");
        assertReason(() -> gate.proposal(undefined, TARGET, locators, 0), FailReason.SCHEMA_INVALID);
        String mistyped = AgentFakes.proposal(TARGET).replace("hipaa.covered_entity", "hipaa.workforce_size");
        assertReason(() -> gate.proposal(mistyped, TARGET, locators, 0), FailReason.SCHEMA_INVALID);
        String tooDeep = ROOT;
        for (int i = 0; i < 16; i++) {
            tooDeep = "{\"op\":\"not\",\"of\":" + tooDeep + "}";
        }
        String deep = withRoot(tooDeep);
        assertReason(() -> gate.proposal(deep, TARGET, locators, 0), FailReason.SCHEMA_INVALID);
    }

    /** {@link AgentFakes#proposal(String)} for TARGET with its predicate root replaced. */
    static String withRoot(String root) {
        String raw = AgentFakes.proposal(TARGET);
        assertThat(raw).contains(ROOT);
        return raw.replace(ROOT, root);
    }

    static void assertReason(ThrowingCallable call, FailReason reason) {
        assertThatThrownBy(call).isInstanceOf(FailClosed.class).extracting("reason").isEqualTo(reason);
    }
}
