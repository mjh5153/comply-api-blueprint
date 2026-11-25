package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-08"})
class EcfrDesignatorsTest {
    @Test
    @Tag("NORM-08")
    void NORM08_leadingDesignatorsAreReadInOrderAndOnlyAtTheStart() {
        EcfrDesignators.Leading compound = EcfrDesignators.leading("(1)(i) Standard: Security management process.");
        assertThat(compound.tokens()).containsExactly("1", "i");
        assertThat(compound.rest()).isEqualTo("Standard: Security management process.");
        assertThat(EcfrDesignators.leading("Act means the Social Security Act.").tokens()).isEmpty();
        assertThat(EcfrDesignators.leading("(Reserved)").tokens()).isEmpty();
        assertThat(EcfrDesignators.leading("(b)(1) Business associate contracts.").tokens()).containsExactly("b", "1");
    }

    @Test
    @Tag("NORM-08")
    void NORM08_levelsFollowCfrConventionsIncludingRomanAndItalicAmbiguity() {
        assertThat(levels("a", "1", "i", "A", "1", "2", "B", "2", "b")).containsExactly(1, 2, 3, 4, 5, 5, 4, 2, 1);
        assertThat(levels("h", "1", "i")).containsExactly(1, 2, 1);
        assertThat(levels("a", "1", "i", "ii", "v")).containsExactly(1, 2, 3, 3, 3);
        assertThat(levels("c", "1", "A", "B", "2")).containsExactly(1, 2, 4, 4, 2);
        assertThat(levels("1", "i")).containsExactly(2, 3);
    }

    @Test
    @Tag("NORM-08")
    void NORM08_anEmbeddedDesignatorAfterADashOrColonIsFound() {
        EcfrDesignators.Embedded dash = EcfrDesignators.embedded("Standard—(1) General rule. A covered entity shall")
                .orElseThrow();
        assertThat(dash.head()).isEqualTo("Standard");
        assertThat(dash.token()).isEqualTo("1");
        assertThat(dash.tail()).isEqualTo("General rule. A covered entity shall");
        EcfrDesignators.Embedded colon = EcfrDesignators.embedded("Business associate: (1) Except as provided")
                .orElseThrow();
        assertThat(colon.head()).isEqualTo("Business associate");
        assertThat(colon.tail()).isEqualTo("Except as provided");
        assertThat(EcfrDesignators.embedded("A covered entity must, in accordance with § 164.306:")).isEmpty();
        assertThat(EcfrDesignators.embedded("Written notice. (i) Written notification")).isEmpty();
    }

    private static List<Integer> levels(String... tokens) {
        EcfrDesignators.Path path = new EcfrDesignators.Path();
        List<Integer> result = new ArrayList<>();
        for (String token : tokens) {
            EcfrDesignators.Placement placement = path.place(token);
            path.push(token, placement.level(), token);
            result.add(placement.level());
        }
        return result;
    }
}
