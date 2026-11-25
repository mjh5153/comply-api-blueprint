package io.github.mjh5153.comply.normalization.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.SourceEffectiveTime;
import io.github.mjh5153.comply.shared.domain.SourcePublishedTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-04"})
class NormalizedDocumentTest {
    private static final SourcePublishedTime NO_PUBLISHED = SourcePublishedTime.unknown("not stated");
    private static final SourceEffectiveTime NO_EFFECTIVE = SourceEffectiveTime.unknown("not stated");

    private static NormalizedUnit unit(String locator, String parent, int ordinal, UnitKind kind) {
        return new NormalizedUnit(locator, parent, ordinal, kind, Map.of());
    }

    @Test
    @Tag("FR-04")
    void FR04_aDocumentIsANonEmptyTreeWithUniqueLocatorsAndParentsBeforeChildren() {
        NormalizedDocument ok = new NormalizedDocument(List.of(unit("nist:ac-2", null, 1, UnitKind.CONTROL),
                unit("nist:ac-2.1", "nist:ac-2", 1, UnitKind.CONTROL_ENHANCEMENT),
                unit("nist:ac-2/ac-2_smt", "nist:ac-2", 2, UnitKind.PART)), NO_PUBLISHED, NO_EFFECTIVE, null);

        assertThat(ok.countsByKind()).containsEntry(UnitKind.CONTROL, 1).containsEntry(UnitKind.PART, 1)
                .doesNotContainKey(UnitKind.NOTE);
        assertThatThrownBy(() -> new NormalizedDocument(List.of(), NO_PUBLISHED, NO_EFFECTIVE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedDocument(List.of(unit("nist:ac-2", null, 1, UnitKind.CONTROL),
                unit("nist:ac-2", null, 2, UnitKind.CONTROL)), NO_PUBLISHED, NO_EFFECTIVE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NormalizedDocument(List.of(
                unit("nist:ac-2.1", "nist:ac-2", 1, UnitKind.CONTROL_ENHANCEMENT),
                unit("nist:ac-2", null, 1, UnitKind.CONTROL)), NO_PUBLISHED, NO_EFFECTIVE, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(NormalizedDocument.ECFR_EDITION_NOTE)
                .isEqualTo("eCFR editorial compilation; not the official legal edition");
    }
}
