package io.github.mjh5153.comply.rules.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-14"})
class PredicateTypeCheckTest {
    static final Map<String, FactDefinition> FACTS = Map.of(
            "hipaa.covered_entity", new FactDefinition("hipaa.covered_entity", FactType.BOOLEAN, List.of(), 1, true),
            "hipaa.entity_type", new FactDefinition("hipaa.entity_type", FactType.ENUM,
                    List.of("HEALTH_PLAN", "HEALTH_CARE_CLEARINGHOUSE", "HEALTH_CARE_PROVIDER"), 1, true),
            "hipaa.workforce_size", new FactDefinition("hipaa.workforce_size", FactType.NUMBER, List.of(), 1, true));
    static final Set<String> LOCATORS = Set.of("ecfr:45/164.104", "ecfr:45/164.104(b)");

    @Test
    @Tag("AGT-14")
    void AGT14_aWellTypedPredicateHasNoFindings() {
        Predicate p = new Predicate.All(List.of(
                new Predicate.FactEquals("hipaa.covered_entity", Boolean.TRUE),
                new Predicate.FactIn("hipaa.entity_type", List.of("HEALTH_PLAN")),
                new Predicate.FactAtLeast("hipaa.workforce_size", new BigDecimal("50")),
                new Predicate.ScopeIncludes("ecfr:45/164.104"),
                new Predicate.ExceptionClause("ecfr:45/164.104(b)", new Predicate.FactExists("hipaa.entity_type"))));
        assertThat(PredicateTypeCheck.check(p, FACTS, LOCATORS)).isEmpty();
    }

    @Test
    @Tag("AGT-14")
    void AGT14_unknownFactsTypeMismatchesDisallowedValuesAndLimitsAreReported() {
        assertThat(kinds(new Predicate.FactExists("hipaa.unknown"))).containsExactly(PredicateFinding.Kind.FACT_UNDEFINED);
        assertThat(kinds(new Predicate.FactEquals("hipaa.covered_entity", "yes")))
                .containsExactly(PredicateFinding.Kind.TYPE_MISMATCH);
        assertThat(kinds(new Predicate.FactAtLeast("hipaa.entity_type", BigDecimal.ONE)))
                .containsExactly(PredicateFinding.Kind.TYPE_MISMATCH);
        assertThat(kinds(new Predicate.FactIn("hipaa.entity_type", List.of("HOSPITAL"))))
                .containsExactly(PredicateFinding.Kind.VALUE_NOT_ALLOWED);
        assertThat(kinds(new Predicate.ScopeIncludes("ecfr:45/999.1"))).containsExactly(PredicateFinding.Kind.LOCATOR_UNKNOWN);
        Predicate deep = new Predicate.FactExists("hipaa.covered_entity");
        for (int i = 0; i < PredicateTypeCheck.MAX_DEPTH; i++) {
            deep = new Predicate.Not(deep);
        }
        assertThat(kinds(deep)).containsExactly(PredicateFinding.Kind.DEPTH_EXCEEDED);
        List<Predicate> wide = new ArrayList<>();
        for (int i = 0; i < PredicateTypeCheck.MAX_NODES; i++) {
            wide.add(new Predicate.FactExists("hipaa.covered_entity"));
        }
        assertThat(kinds(new Predicate.Any(wide))).containsExactly(PredicateFinding.Kind.NODES_EXCEEDED);
    }

    @Test
    @Tag("DEC-AST")
    void DECAST_anExceptionIsLegalOnlyAtTheRootOrDirectlyUnderAll() {
        Predicate cond = new Predicate.FactExists("hipaa.covered_entity");
        Predicate ex = new Predicate.ExceptionClause("ecfr:45/164.104(b)", cond);
        assertThat(kinds(ex)).isEmpty();
        assertThat(kinds(new Predicate.All(List.of(cond, ex)))).isEmpty();
        assertThat(kinds(new Predicate.Any(List.of(cond, ex))))
                .containsExactly(PredicateFinding.Kind.MISPLACED_EXCEPTION);
        assertThat(kinds(new Predicate.Not(ex))).containsExactly(PredicateFinding.Kind.MISPLACED_EXCEPTION);
        assertThat(kinds(new Predicate.Any(List.of(new Predicate.All(List.of(cond, ex))))))
                .isEmpty();
        assertThat(kinds(new Predicate.All(List.of(new Predicate.Any(List.of(cond, ex))))))
                .containsExactly(PredicateFinding.Kind.MISPLACED_EXCEPTION);
        // An exception directly inside another exception's unless has the exception as its parent, not all.
        assertThat(kinds(new Predicate.ExceptionClause("ecfr:45/164.104(b)", ex)))
                .containsExactly(PredicateFinding.Kind.MISPLACED_EXCEPTION);
        assertThat(kinds(new Predicate.ExceptionClause("ecfr:45/164.104(b)", new Predicate.All(List.of(ex)))))
                .isEmpty();
    }

    private static List<PredicateFinding.Kind> kinds(Predicate p) {
        return PredicateTypeCheck.check(p, FACTS, LOCATORS).stream().map(PredicateFinding::kind).toList();
    }
}
