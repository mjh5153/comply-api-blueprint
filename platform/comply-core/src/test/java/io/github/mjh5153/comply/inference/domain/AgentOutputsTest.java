package io.github.mjh5153.comply.inference.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.Predicate;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DATA-34", "AGT-17", "AGT-18"})
class AgentOutputsTest {
    static final RuleProposal P = new RuleProposal("ecfr:45/164.104", new Predicate.FactExists("hipaa.covered_entity"),
            List.of("hipaa.covered_entity"), List.of("scope of 'health plan' unclear"),
            new Confidence(ConfidenceLevel.MEDIUM, ConfidenceLevel.HIGH), List.of("ecfr:45/164.104"),
            RuleProposal.OPERATION);

    @Test
    @Tag("DATA-34")
    void DATA34_confidenceIsPerFieldAndCategoricalNeverOneScore() {
        assertThat(Arrays.stream(Confidence.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("predicate", "citation");
        assertThat(Arrays.stream(Confidence.class.getRecordComponents()).map(RecordComponent::getType))
                .containsOnly(ConfidenceLevel.class);
        assertThat(Arrays.stream(RuleProposal.class.getRecordComponents()).map(RecordComponent::getType))
                .doesNotContain(double.class, float.class, Double.class, Float.class, BigDecimal.class);
    }

    @Test
    @Tag("AGT-17")
    void AGT17_theVerifierViewOmitsAmbiguitiesAndConfidence() {
        VerifierView view = P.forVerifier();
        assertThat(view).isEqualTo(new VerifierView(P.unitLocator(), P.predicate(), P.requiredFacts(),
                P.supportingLocators()));
        assertThat(Arrays.stream(VerifierView.class.getRecordComponents()).map(RecordComponent::getName))
                .doesNotContain("ambiguities", "confidence", "reasoning");
    }

    @Test
    @Tag("AGT-18")
    void AGT18_aPassWithFindingsOrAFailWithoutFindingsIsInvalid() {
        VerifierFinding f = new VerifierFinding(VerifierCode.NOT_ENTAILED, "ecfr:45/164.104");
        assertThat(new VerifierVerdict(VerifierVerdict.Outcome.PASS, List.of()).passed()).isTrue();
        assertThat(new VerifierVerdict(VerifierVerdict.Outcome.FAIL, List.of(f)).passed()).isFalse();
        assertThatThrownBy(() -> new VerifierVerdict(VerifierVerdict.Outcome.PASS, List.of(f)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new VerifierVerdict(VerifierVerdict.Outcome.FAIL, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Arrays.stream(VerifierVerdict.class.getRecordComponents()).map(RecordComponent::getType))
                .doesNotContain(Predicate.class, RuleProposal.class);
    }
}
