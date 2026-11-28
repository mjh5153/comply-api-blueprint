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

@Implements({"NORM-16", "DATA-34", "AC-05"})
class DraftValidatorTest {
    static final ContentHash H1 = ContentHash.parse("sha256:" + "a".repeat(64));
    static final RecordedInstant T0 = new RecordedInstant(Instant.parse("2026-11-01T00:00:00Z"));
    static final MemberRun RUN = new MemberRun(UUID.randomUUID(), SourceId.of("nist-sp-800-53-r5"), "catalog", H1, T0);

    static DraftSnapshot draft(boolean runSucceeded, UnitCheck... units) {
        return new DraftSnapshot(UUID.randomUUID(), DraftState.DRAFT_PARSED, 0,
                new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z")), RUN, runSucceeded, units.length, List.of(units),
                List.of());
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
        MemberRun sameRun = RUN;
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(sameRun))).containsExactly(FindingCode.CURRENT_CONFLICT);
        MemberRun newer = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), H1,
                new RecordedInstant(T0.value().plusSeconds(60)));
        assertThat(DraftValidator.check(draft(false, ROOT, new UnitCheck("nist:ac-1", "nist:zz", false)),
                List.of(sameRun, newer)))
                .containsExactly(FindingCode.RUN_NOT_SUCCEEDED, FindingCode.UNIT_SCHEMA_INVALID,
                        FindingCode.LOCATOR_MISSING, FindingCode.DUPLICATE_CITATION, FindingCode.CURRENT_CONFLICT,
                        FindingCode.STALE_DRAFT);
    }

    @Test
    @Tag("NORM-16")
    @Tag("FR-07")
    void NORM16_FR07_aConflictMeansTheSameNormalizationRun() {
        MemberRun parserFix = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), RUN.contentHash(),
                new RecordedInstant(T0.value().minusSeconds(60)));
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(parserFix))).isEmpty();
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(RUN))).containsExactly(FindingCode.CURRENT_CONFLICT);
    }

    @Test
    @Tag("NORM-16")
    @Tag("FR-07")
    void NORM16_FR07_aDraftOlderThanTheCurrentMemberIsStale() {
        MemberRun newer = new MemberRun(UUID.randomUUID(), RUN.sourceId(), RUN.requestKey(), H1,
                new RecordedInstant(T0.value().plusSeconds(1)));
        MemberRun otherRequest = new MemberRun(UUID.randomUUID(), RUN.sourceId(), "other-key", H1,
                new RecordedInstant(T0.value().plusSeconds(1)));
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(newer))).containsExactly(FindingCode.STALE_DRAFT);
        assertThat(DraftValidator.check(draft(true, ROOT), List.of(otherRequest))).isEmpty();
    }

    static DraftSnapshot withProposals(DraftSnapshot d, ProposalCheck... proposals) {
        return new DraftSnapshot(d.draftId(), DraftState.DRAFT_AI_PROPOSED, d.version(), d.createdAt(), d.run(),
                d.runSucceeded(), d.recordedUnitCount(), d.units(), List.of(proposals));
    }

    static ProposalCheck check(ProposalStatus status, boolean predicate, boolean facts, boolean locators) {
        return new ProposalCheck(UUID.randomUUID(), status, predicate, facts, locators);
    }

    @Test
    @Tag("DATA-34")
    @Tag("AC-05")
    void DATA34_AC05_acceptedProposalsMustNameDefinedFactsAndValidPredicates() {
        DraftSnapshot clean = draft(true, ROOT);
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.ACCEPTED, true, true, true),
                check(ProposalStatus.REJECTED, false, false, false),
                check(ProposalStatus.VERIFIER_FAILED, true, true, true)), List.of()))
                .containsExactly(FindingCode.PROPOSAL_UNDECIDED);
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.ACCEPTED, true, true, true),
                check(ProposalStatus.REJECTED, false, false, false)), List.of())).isEmpty();
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.AI_PROPOSED, true, true, true)), List.of()))
                .containsExactly(FindingCode.PROPOSAL_UNDECIDED);
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.ACCEPTED, false, false, false),
                check(ProposalStatus.ACCEPTED, true, false, true)), List.of()))
                .containsExactly(FindingCode.LOCATOR_MISSING, FindingCode.PREDICATE_INVALID, FindingCode.FACT_UNDEFINED);
        // a rejected proposal's defects never block the draft
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.REJECTED, false, false, false)), List.of())).isEmpty();
    }

    @Test
    @Tag("AC-05")
    @Tag("NORM-16")
    void AC05_NORM16_aVerifierFailedProposalIsUndecidedUntilAHumanRejectsIt() {
        DraftSnapshot clean = draft(true, ROOT);
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.VERIFIER_FAILED, true, true, true)), List.of()))
                .containsExactly(FindingCode.PROPOSAL_UNDECIDED);
        // only the undecided finding: an undecided proposal's defects are checked once a human accepts it
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.VERIFIER_FAILED, false, false, false),
                check(ProposalStatus.ACCEPTED, true, true, true)), List.of()))
                .containsExactly(FindingCode.PROPOSAL_UNDECIDED);
        assertThat(ProposalStatus.values()).filteredOn(ProposalStatus::undecided)
                .containsExactly(ProposalStatus.AI_PROPOSED, ProposalStatus.VERIFIER_FAILED);
        // the only way out for a human is reject
        assertThat(ProposalStatus.VERIFIER_FAILED.canMoveTo(ProposalStatus.REJECTED)).isTrue();
        assertThat(ProposalStatus.VERIFIER_FAILED.canMoveTo(ProposalStatus.ACCEPTED)).isFalse();
        assertThat(DraftValidator.check(withProposals(clean,
                check(ProposalStatus.REJECTED, true, true, true)), List.of())).isEmpty();
    }
}
