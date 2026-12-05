package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.CountingDataSource;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.review.application.read.CitedUnit;
import io.github.mjh5153.comply.review.application.read.DecisionEntry;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.application.read.ProposalDetail;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05", "RGW-API-06"})
class JdbcReviewReadRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final String BODY = "{\"schemaVersion\":\"rule-proposal/1\",\"unitLocator\":\"nist:ac-1\","
            + "\"confidence\":{\"predicate\":\"HIGH\",\"citation\":\"MEDIUM\"},"
            + "\"supportingLocators\":[\"nist:ac-1\",\"nist:catalog\",\"nist:missing\"]}";
    static final UUID ZERO = new UUID(0, 0);

    final CountingDataSource counting = new CountingDataSource(DB.loginAs("api_rw").dataSource());
    final JdbcReviewReadRepository repository = new JdbcReviewReadRepository(counting.dataSource());

    /** A random far-future window owned by one test (D11). */
    static Instant window() {
        return Instant.parse("2300-01-01T00:00:00Z")
                .plusSeconds(ThreadLocalRandom.current().nextLong(1, 1_000_000_000L) * 100);
    }

    static void decision(UUID draftId, String action, String outcome, String findings, int secondsAgo) {
        DB.admin().sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, findings)
                values (:id, :d, :a, :o, 'reviewer-it', 'CATALOG_REVIEWER', now() - make_interval(secs => :ago),
                    cast(:f as text[]))""")
                .param("id", UUID.randomUUID()).param("d", draftId).param("a", action).param("o", outcome)
                .param("f", findings).param("ago", secondsAgo).update();
    }

    @Test
    @Tag("RGW-API-01")
    @Tag("RGW-API-06")
    void RGWAPI01_RGWAPI06_draftPageIsNewestFirstWithRunFieldsAndCountsInTwoStatements() {
        Instant w = window();
        UUID d0 = SEEDS.nistDraftCreatedAt(w).draftId();
        UUID d1 = SEEDS.nistDraftCreatedAt(w.plusSeconds(1)).draftId();
        UUID d2 = SEEDS.nistDraftCreatedAt(w.plusSeconds(2)).draftId();
        AgentSeeds.Staged staged = AgentSeeds.stagedProposalOn(DB, d2, "AI_PROPOSED", BODY);
        AgentSeeds.extraProposal(DB, staged, "nist:catalog", "VERIFIER_FAILED", "[]");

        counting.reset();
        List<DraftSummary> page = repository.drafts(null, new DraftKey(w.plusSeconds(3), ZERO), 10);

        assertThat(counting.statements()).isEqualTo(2);
        assertThat(page).extracting(DraftSummary::draftId).startsWith(d2, d1, d0);
        DraftSummary newest = page.get(0);
        assertThat(newest.state()).isEqualTo(DraftState.DRAFT_AI_PROPOSED);
        assertThat(newest.version()).isEqualTo(1);
        assertThat(newest.createdAt()).isEqualTo(w.plusSeconds(2));
        assertThat(newest.sourceId()).isEqualTo("nist-sp-800-53-r5");
        assertThat(newest.parserId()).isEqualTo("oscal-catalog-json");
        assertThat(newest.requestKey()).startsWith("r");
        assertThat(newest.unitCount()).isEqualTo(2);
        assertThat(newest.sourcePublished()).isNull();
        assertThat(newest.editionNote()).isNull();
        assertThat(newest.proposalCounts()).containsExactly(entry(ProposalStatus.AI_PROPOSED, 1L),
                entry(ProposalStatus.VERIFIER_FAILED, 1L), entry(ProposalStatus.ACCEPTED, 0L),
                entry(ProposalStatus.REJECTED, 0L));
        assertThat(page.get(1).proposalCounts().values()).containsOnly(0L);

        counting.reset();
        assertThat(repository.drafts(null, new DraftKey(Instant.parse("1970-01-01T00:00:00Z"), ZERO), 10)).isEmpty();
        assertThat(counting.statements()).as("no count query for an empty page").isEqualTo(1);
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_stateFilterAndKeysetCursorAreStableAcrossInsertsAndTies() {
        Instant w = window();
        UUID d0 = SEEDS.nistDraftCreatedAt(w).draftId();
        UUID d1 = SEEDS.nistDraftCreatedAt(w.plusSeconds(1)).draftId();
        UUID d2 = SEEDS.nistDraftCreatedAt(w.plusSeconds(2)).draftId();
        UUID d3 = SEEDS.nistDraftCreatedAt(w.plusSeconds(3)).draftId();
        DraftKey start = new DraftKey(w.plusSeconds(4), ZERO);

        List<DraftSummary> first = repository.drafts(null, start, 2);
        assertThat(first).extracting(DraftSummary::draftId).containsExactly(d3, d2);
        SEEDS.nistDraftCreatedAt(w.plusSeconds(2).plusMillis(500)); // newer than the cursor: never on a later page
        List<DraftSummary> second = repository.drafts(null, first.get(1).key(), 2);
        assertThat(second).extracting(DraftSummary::draftId).containsExactly(d1, d0);

        DB.admin().sql("update comply.catalog_draft set state = 'VALIDATED', version = version + 1 where draft_id = :d")
                .param("d", d1).update();
        List<DraftSummary> validated = repository.drafts(DraftState.VALIDATED, start, 10);
        assertThat(validated.get(0).draftId()).isEqualTo(d1);
        assertThat(validated).extracting(DraftSummary::draftId).doesNotContain(d0, d2, d3);

        Instant tie = w.plusSeconds(50);
        UUID a = SEEDS.nistDraftCreatedAt(tie).draftId();
        UUID b = SEEDS.nistDraftCreatedAt(tie).draftId();
        List<DraftSummary> one = repository.drafts(null, new DraftKey(tie.plusSeconds(1), ZERO), 1);
        List<DraftSummary> other = repository.drafts(null, one.get(0).key(), 1);
        assertThat(List.of(one.get(0).draftId(), other.get(0).draftId())).containsExactlyInAnyOrder(a, b);
    }

    @Test
    @Tag("RGW-API-02")
    @Tag("RGW-API-06")
    void RGWAPI02_RGWAPI06_draftDetailAndDraftOnlyHistoryInThreeStatements() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.rejectProposal(DB, staged); // a RULE_PROPOSAL decision: not in the draft history (D9)
        decision(staged.draftId(), "VALIDATE", "FAILED", "{LOCATOR_MISSING}", 60);
        decision(staged.draftId(), "VALIDATE", "SUCCEEDED", "{}", 30);

        counting.reset();
        DraftSummary summary = repository.draft(staged.draftId()).orElseThrow();
        List<DecisionEntry> history = repository.draftHistory(staged.draftId());

        assertThat(counting.statements()).isEqualTo(3);
        assertThat(summary.proposalCounts().get(ProposalStatus.REJECTED)).isEqualTo(1L);
        assertThat(history).extracting(DecisionEntry::action, DecisionEntry::outcome)
                .containsExactly(tuple("VALIDATE", "FAILED"), tuple("VALIDATE", "SUCCEEDED"));
        assertThat(history.get(0).findings()).containsExactly("LOCATOR_MISSING");
        assertThat(history.get(0).role()).isEqualTo("CATALOG_REVIEWER");
        assertThat(history.get(0).subjectRef()).isEqualTo("reviewer-it");
        assertThat(history.get(0).reason()).isNull();
        assertThat(history.get(0).decidedAt()).isBefore(history.get(1).decidedAt());
        assertThat(repository.draft(UUID.randomUUID())).isEmpty();
        assertThat(repository.draftHistory(UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("RGW-API-03")
    @Tag("RGW-API-06")
    void RGWAPI03_RGWAPI06_proposalPageOrdersByLocatorFiltersAndUsesTwoStatements() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.extraProposal(DB, staged, "nist:catalog", "VERIFIER_FAILED",
                "[{\"code\":\"NOT_ENTAILED\",\"locator\":\"nist:catalog\"}]");
        AgentSeeds.extraProposal(DB, staged, "nist:zz", "AI_PROPOSED", "[]");

        counting.reset();
        List<ProposalSummary> all = repository.proposals(staged.draftId(), null, null, 10);

        assertThat(counting.statements()).isEqualTo(2);
        assertThat(all).extracting(ProposalSummary::unitLocator).containsExactly("nist:ac-1", "nist:catalog", "nist:zz");
        assertThat(all.get(0).confidencePredicate()).isEqualTo("HIGH");
        assertThat(all.get(0).confidenceCitation()).isEqualTo("MEDIUM");
        assertThat(all.get(0).findingCount()).isZero();
        assertThat(all.get(1).findingCount()).isEqualTo(1);
        assertThat(all.get(1).status()).isEqualTo(ProposalStatus.VERIFIER_FAILED);
        assertThat(all.get(0).stagedAt()).isNotNull();

        assertThat(repository.proposals(staged.draftId(), ProposalStatus.VERIFIER_FAILED, null, 10))
                .extracting(ProposalSummary::unitLocator).containsExactly("nist:catalog");
        assertThat(repository.proposals(staged.draftId(), null, all.get(0).key(), 1))
                .extracting(ProposalSummary::unitLocator).containsExactly("nist:catalog");
        assertThatThrownBy(() -> repository.proposals(UUID.randomUUID(), null, null, 10)).isInstanceOfSatisfying(
                ReviewException.class, e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RGW-API-04")
    @Tag("RGW-API-05")
    @Tag("RGW-API-06")
    void RGWAPI04_RGWAPI05_RGWAPI06_proposalDetailCitesUnitsAndHidesCrossDraftIds() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED", BODY);
        AgentSeeds.rejectProposal(DB, staged);

        counting.reset();
        ProposalDetail detail = repository.proposal(staged.draftId(), staged.proposalId()).orElseThrow();

        assertThat(counting.statements()).isEqualTo(3);
        assertThat(detail.status()).isEqualTo(ProposalStatus.REJECTED);
        assertThat(detail.unitLocator()).isEqualTo("nist:ac-1");
        assertThat(detail.bodyJson()).contains("rule-proposal/1");
        assertThat(detail.findingsJson()).isEqualTo("[]");
        assertThat(detail.modelId()).isEqualTo("scripted-model");
        assertThat(detail.promptVersion()).isEqualTo("rule-proposal.v1");
        assertThat(detail.citedUnits()).extracting(CitedUnit::locator, CitedUnit::kind)
                .containsExactly(tuple("nist:ac-1", "CONTROL"), tuple("nist:catalog", "PART"),
                        tuple("nist:missing", null));
        assertThat(detail.citedUnits().get(0).bodyJson()).contains("Policy and Procedures");
        assertThat(detail.citedUnits().get(2).bodyJson()).isNull();
        assertThat(detail.history()).extracting(DecisionEntry::action, DecisionEntry::reason)
                .containsExactly(tuple("REJECT_PROPOSAL", "NOT_ENTAILED"));

        AgentSeeds.Staged other = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        counting.reset();
        assertThat(repository.proposal(other.draftId(), staged.proposalId())).isEmpty();
        assertThat(counting.statements()).as("nothing more is read for a miss").isEqualTo(1);
        assertThat(repository.proposal(UUID.randomUUID(), staged.proposalId())).isEmpty();
        assertThat(repository.proposal(staged.draftId(), UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("RGW-API-04")
    void RGWAPI04_aBodyWithoutSupportingLocatorsCitesOnlyItsUnit() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        ProposalDetail detail = repository.proposal(staged.draftId(), staged.proposalId()).orElseThrow();
        assertThat(detail.citedUnits()).extracting(CitedUnit::locator).containsExactly("nist:ac-1");
        assertThat(detail.history()).isEmpty();
    }
}
