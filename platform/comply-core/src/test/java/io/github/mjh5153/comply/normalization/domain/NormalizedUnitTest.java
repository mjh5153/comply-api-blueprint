package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-01", "DOM-01"})
class NormalizedUnitTest {
    @Test
    @Tag("NORM-01")
    void NORM01_theMinimumRecordTypesExist() {
        assertThat(UnitKind.values()).extracting(Enum::name).containsExactly("CONTROL", "CONTROL_ENHANCEMENT",
                "PARAMETER", "PART", "SUBPART", "SECTION", "DEFINITION", "APPLICABILITY", "REQUIREMENT",
                "EXCEPTION", "NOTE");
    }

    @Test
    @Tag("DOM-01")
    void DOM01_aUnitBodyIsAnImmutableSortedNeutralTree() {
        List<Object> prose = new ArrayList<>(List.of("first"));
        NormalizedUnit unit = new NormalizedUnit("nist:ac-2", null, 1, UnitKind.CONTROL,
                UnitBody.of(Map.of("title", "Account Management", "id", "ac-2", "prose", prose, "withdrawn", false)));
        prose.add("second");

        assertThat(unit.body().keySet()).containsExactly("id", "prose", "title", "withdrawn");
        assertThat(unit.body().get("prose")).isEqualTo(List.of("first"));
        assertThatThrownBy(() -> unit.body().put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> UnitBody.of(Map.of("n", 1.5d))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedUnit("", null, 1, UnitKind.CONTROL, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedUnit("nist:ac-2", null, 0, UnitKind.CONTROL, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedUnit("nist:ac-2", "nist:ac-2", 1, UnitKind.CONTROL, Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
