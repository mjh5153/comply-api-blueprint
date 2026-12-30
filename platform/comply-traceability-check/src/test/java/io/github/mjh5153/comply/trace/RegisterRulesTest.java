package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class RegisterRulesTest {

    private static String fixture(String name) throws Exception {
        try (var in = RegisterRulesTest.class.getResourceAsStream("/fixtures/register/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_validRegisterProducesNoErrorsAndNormalizesWrappedQuotes() throws Exception {
        String source = fixture("source.md");
        String hash = Hashing.sha256Hex(source.getBytes(StandardCharsets.UTF_8));
        SpecRegister register = SpecRegister.parse(fixture("spec-ok.md").replace("HASH_PLACEHOLDER_REPLACED_IN_TEST", hash));

        assertThat(register.rows()).extracting(RequirementRow::id)
                .containsExactly("ING-01", "SEC-01", "DEC-X-Y", "FUT-01");
        assertThat(register.byFlatId()).containsKey("DECXY");
        assertThat(RegisterRules.check(register, source, hash)).isEmpty();
    }

    @Test
    @Tag("DEC-TRACE")
    void DECTRACE_reportsHashQuoteDuplicateMalformedCollisionSectionAndReasonErrors() throws Exception {
        String source = fixture("source.md");
        String hash = Hashing.sha256Hex(source.getBytes(StandardCharsets.UTF_8));
        SpecRegister register = SpecRegister.parse(fixture("spec-bad.md"));

        List<String> errors = RegisterRules.check(register, source, hash);

        assertThat(errors).anyMatch(e -> e.startsWith("rule 1: source hash"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 1: ING-01 quote not found"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 2: duplicate id ING-01"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 2: malformed register line") && e.contains("SEC-0 1"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 2: ABCD-1 collides with ABC-D1"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 3: SEC-02 has no spec section"));
        assertThat(errors).anyMatch(e -> e.startsWith("rule 3: SEC-03 DEFERRED/REJECTED without reason"));
    }

    @Test
    @Tag("PROC-02")
    @Tag("DEC-TRACE")
    void PROC02_DECTRACE_phaseOrderingTreatsP1PlusAsP1() {
        assertThat(Phase.rank("P0")).isZero();
        assertThat(Phase.rank("P1+")).isEqualTo(1);
        assertThat(Phase.isDue("P1+", "P1")).isTrue();
        assertThat(Phase.isDue("P2a", "P1")).isFalse();
        assertThat(Phase.isDue("P0", "P1")).isTrue();
        assertThat(Phase.isDue("—", "P5a")).isFalse();
    }

    @Test
    @Tag("DEC-P2-SPLIT")
    @Tag("PROC-02")
    void DECP2SPLIT_PROC02_phaseTwoSlicesOrderBetweenP1AndP3() {
        assertThat(Phase.rank("P1")).isLessThan(Phase.rank("P2a"));
        assertThat(Phase.rank("P2a")).isLessThan(Phase.rank("P2b"));
        assertThat(Phase.rank("P2b")).isLessThan(Phase.rank("P3a"));
        assertThat(Phase.isDue("P2a", "P2a")).isTrue();
        assertThat(Phase.isDue("P2b", "P2a")).isFalse();
        assertThat(Phase.isDue("P2a", "P1")).isFalse();
        assertThat(Phase.isDue("P2b", "P3a")).isTrue();
        assertThatThrownBy(() -> Phase.rank("P2")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P2c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P2a+")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DEC-P3-SPLIT")
    @Tag("PROC-02")
    @Implements({"DEC-P3-SPLIT", "PROC-02"})
    void DECP3SPLIT_PROC02_phaseThreeSlicesOrderBetweenP2bAndP4() {
        assertThat(Phase.rank("P2b")).isLessThan(Phase.rank("P3a"));
        assertThat(Phase.rank("P3a")).isLessThan(Phase.rank("P3b"));
        assertThat(Phase.rank("P3b")).isLessThan(Phase.rank("P4a"));
        assertThat(Phase.isDue("P3a", "P3a")).isTrue();
        assertThat(Phase.isDue("P3b", "P3a")).isFalse();
        assertThat(Phase.isDue("P3a", "P3b")).isTrue();
        assertThat(Phase.isDue("P2b", "P3a")).isTrue();
        assertThatThrownBy(() -> Phase.rank("P3")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P3c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P3a+")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DEC-P4-SPLIT")
    @Tag("PROC-02")
    @Implements({"DEC-P4-SPLIT", "PROC-02"})
    void DECP4SPLIT_PROC02_phaseFourSlicesOrderBetweenP3bAndP5() {
        assertThat(Phase.rank("P3b")).isLessThan(Phase.rank("P4a"));
        assertThat(Phase.rank("P4a")).isLessThan(Phase.rank("P4b"));
        assertThat(Phase.rank("P4b")).isLessThan(Phase.rank("P5a"));
        assertThat(Phase.isDue("P4a", "P4a")).isTrue();
        assertThat(Phase.isDue("P4b", "P4a")).isFalse();
        assertThat(Phase.isDue("P4a", "P4b")).isTrue();
        assertThat(Phase.isDue("P3b", "P4a")).isTrue();
        assertThatThrownBy(() -> Phase.rank("P4")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P4c")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Phase.rank("P4a+")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DEC-P5-SPLIT")
    @Tag("PROC-02")
    @Implements({"DEC-P5-SPLIT", "PROC-02"})
    void DECP5SPLIT_PROC02_phaseFiveSlicesFollowP4bAndP5IsUnknown() {
        assertThat(Phase.rank("P4b")).isLessThan(Phase.rank("P5a"));
        assertThat(Phase.rank("P5a")).isLessThan(Phase.rank("P5b"));
        assertThatThrownBy(() -> Phase.rank("P5")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DEC-RGW-ORDER")
    @Tag("PROC-02")
    @Implements({"DEC-RGW-ORDER", "PROC-02"})
    void DECRGWORDER_PROC02_rgwSlicesSitBetweenP5aAndP5b() {
        List<String> order = List.of("P5a", "RGW-1", "RGW-2", "RGW-3", "RGW-4", "RGW-5", "RGW-6", "P5b");
        for (int i = 1; i < order.size(); i++) {
            assertThat(Phase.rank(order.get(i - 1))).as(order.get(i)).isLessThan(Phase.rank(order.get(i)));
        }
        assertThat(Phase.isDue("RGW-1", "RGW-1")).isTrue();
        assertThat(Phase.isDue("P5a", "RGW-1")).isTrue();
        assertThat(Phase.isDue("RGW-2", "RGW-1")).isFalse();
        assertThat(Phase.isDue("P5b", "RGW-1")).isFalse();
        for (String bad : List.of("RGW", "RGW-0", "RGW-7", "RGW-1+", "rgw-1")) {
            assertThatThrownBy(() -> Phase.rank(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        // An RGW row with a broken ID is reported as malformed, not silently skipped.
        assertThat(SpecRegister.parse("| RGW-API 99 | RGW-1 | (session decision) | RGW | T | PLANNED |\n")
                .malformedLines()).hasSize(1);
    }

    @Test
    @Tag("DEC-PERF-ORDER")
    @Implements({"DEC-PERF-ORDER"})
    void DECPERFORDER_perfSliceRanksAfterP5b() {
        assertThat(Phase.rank("P5b")).isLessThan(Phase.rank("PERF-1"));
        assertThat(Phase.isDue("PERF-1", "P5b")).isFalse();
        assertThat(Phase.isDue("P5b", "PERF-1")).isTrue();
        for (String bad : List.of("PERF", "PERF-0", "PERF-2", "perf-1")) {
            assertThatThrownBy(() -> Phase.rank(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        // A PERF row with a broken ID is reported as malformed, not silently skipped.
        assertThat(SpecRegister.parse("| PERF 99 | PERF-1 | (session decision) | PERF | T | PLANNED |\n")
                .malformedLines()).hasSize(1);
    }

    @Test
    @Tag("DEC-RKG-ORDER")
    @Implements({"DEC-RKG-ORDER"})
    void DECRKGORDER_rkgSliceRanksAfterPerf1() {
        assertThat(Phase.rank("PERF-1")).isLessThan(Phase.rank("RKG-0"));
        assertThat(Phase.isDue("RKG-0", "PERF-1")).isFalse();
        assertThat(Phase.isDue("PERF-1", "RKG-0")).isTrue();
        assertThat(Phase.rank("RKG-0")).isLessThan(Phase.rank("RKG-1")); // RKG-1: the catalog diff slice
        for (String bad : List.of("RKG", "RKG-2", "rkg-0")) {
            assertThatThrownBy(() -> Phase.rank(bad)).as(bad).isInstanceOf(IllegalArgumentException.class);
        }
        // An RKG row with a broken ID is reported as malformed, not silently skipped.
        assertThat(SpecRegister.parse("| RKG 99 | RKG-0 | (session decision) | RKG | T | PLANNED |\n")
                .malformedLines()).hasSize(1);
    }
}
