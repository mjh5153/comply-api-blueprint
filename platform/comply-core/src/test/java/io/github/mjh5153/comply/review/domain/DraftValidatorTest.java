package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-16"})
class DraftValidatorTest {
    static final ContentHash H1 = ContentHash.parse("sha256:" + "a".repeat(64));
    static final MemberRun RUN = new MemberRun(UUID.randomUUID(), SourceId.of("nist-sp-800-53-r5"), "catalog", H1);

    static DraftSnapshot draft(boolean runSucceeded, UnitCheck... units) {
        return new DraftSnapshot(UUID.randomUUID(), DraftState.DRAFT_PARSED, 0,
                new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z")), RUN, runSucceeded, units.length, List.of(units));
    }

    static final UnitCheck ROOT = new UnitCheck("nist:ac-1", null, true);
    static final UnitCheck CHILD = new UnitCheck("nist:ac-1_smt", "nist:ac-1", true);

    @Test
    @Tag("NORM-16")
    void NORM16_aCleanDraftHasNoFindings() {
        assertThat(DraftValidator.check(draft(true, ROOT, CHILD), List.of())).isEmpty();
    }

    @Test
    @Tag("NORM-16")
    void NORM16_runNotSucceeded() {
        assertThat(DraftValidator.check(draft(false, ROOT), List.of())).containsExactly(FindingCode.RUN_NOT_SUCCEEDED);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_unitSchemaInvalid() {
        assertThat(DraftValidator.check(draft(true, ROOT, new UnitCheck("nist:ac-2", null, false)), List.of()))
                .containsExactly(FindingCode.UNIT_SCHEMA_INVALID);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_locatorMissing() {
        assertThat(DraftValidator.check(draft(true, ROOT, new UnitCheck("nist:ac-9_smt", "nist:ac-9", true)), List.of()))
                .containsExactly(FindingCode.LOCATOR_MISSING);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_duplicateCitation() {
        assertThat(DraftValidator.check(draft(true, ROOT, new UnitCheck("nist:ac-1", null, true)), List.of()))
                .containsExactly(FindingCode.DUPLICATE_CITATION);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_currentConflictAndFindingsComeInCodeOrder() {
        MemberRun sameContent = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), H1);
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(sameContent))).containsExactly(FindingCode.CURRENT_CONFLICT);
        assertThat(DraftValidator.check(draft(false, ROOT, new UnitCheck("nist:ac-1", "nist:zz", false)), List.of(sameContent)))
                .containsExactly(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.UNIT_SCHEMA_INVALID,
                        FindingCode.LOCATOR_MISSING, FindingCode.DUPLICATE_CITATION, FindingCode.CURRENT_CONFLICT);
    }
}
