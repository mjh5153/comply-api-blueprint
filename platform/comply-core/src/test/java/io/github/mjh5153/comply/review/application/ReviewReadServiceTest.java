package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.ReviewReadRepository;
import io.github.mjh5153.comply.review.application.read.CitedUnit;
import io.github.mjh5153.comply.review.application.read.DecisionEntry;
import io.github.mjh5153.comply.review.application.read.DraftDetail;
import io.github.mjh5153.comply.review.application.read.DraftKey;
import io.github.mjh5153.comply.review.application.read.DraftSummary;
import io.github.mjh5153.comply.review.application.read.Page;
import io.github.mjh5153.comply.review.application.read.ProposalDetail;
import io.github.mjh5153.comply.review.application.read.ProposalKey;
import io.github.mjh5153.comply.review.application.read.ProposalSummary;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RGW-API-01", "RGW-API-02", "RGW-API-03", "RGW-API-04", "RGW-API-05"})
class ReviewReadServiceTest {
    static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

    /** In-memory port: returns what the test put in and records what the service asked for. */
    static final class FakeReads implements ReviewReadRepository {
        List<DraftSummary> drafts = List.of();
        Map<UUID, List<DecisionEntry>> history = new HashMap<>();
        List<ProposalSummary> proposals = List.of();
        Map<UUID, ProposalDetail> details = new HashMap<>();
        Set<UUID> knownDrafts = new HashSet<>();
        int lastFetch;
        Object lastAfter;
        Object lastFilter;

        @Override
        public List<DraftSummary> drafts(DraftState state, DraftKey after, int fetch) {
            lastFetch = fetch;
            lastAfter = after;
            lastFilter = state;
            return drafts.subList(0, Math.min(fetch, drafts.size()));
        }

        @Override
        public Optional<DraftSummary> draft(UUID draftId) {
            return drafts.stream().filter(d -> d.draftId().equals(draftId)).findFirst();
        }

        @Override
        public List<DecisionEntry> draftHistory(UUID draftId) {
            return history.getOrDefault(draftId, List.of());
        }

        @Override
        public List<ProposalSummary> proposals(UUID draftId, ProposalStatus status, ProposalKey after, int fetch) {
            if (!knownDrafts.contains(draftId)) {
                throw new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND);
            }
            lastFetch = fetch;
            lastAfter = after;
            lastFilter = status;
            return proposals.subList(0, Math.min(fetch, proposals.size()));
        }

        @Override
        public Optional<ProposalDetail> proposal(UUID draftId, UUID proposalId) {
            ProposalDetail d = details.get(proposalId);
            return d != null && d.draftId().equals(draftId) ? Optional.of(d) : Optional.empty();
        }
    }

    final FakeReads reads = new FakeReads();
    final ReviewReadService service = new ReviewReadService(reads);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");

    static DraftSummary draft(int secondsAfterT0) {
        return new DraftSummary(UUID.randomUUID(), DraftState.DRAFT_PARSED, 0, T0.plusSeconds(secondsAfterT0),
                "nist-sp-800-53-r5", "r1", "oscal-catalog-json", 2, null, null, Map.of());
    }

    static ProposalSummary proposal(String locator) {
        return new ProposalSummary(UUID.randomUUID(), locator, ProposalStatus.AI_PROPOSED, "HIGH", "MEDIUM", 0, T0);
    }

    static DecisionEntry decision(String action, String outcome, int secondsAfterT0) {
        return new DecisionEntry(action, outcome, "CATALOG_REVIEWER", "reviewer-1", null, List.of(),
                T0.plusSeconds(secondsAfterT0));
    }

    @Test
    @Tag("RGW-API-05")
    void RGWAPI05_readsNeedReviewerOrPublisher() {
        ReviewActor nobody = new ReviewActor("nobody", Set.of());
        UUID id = UUID.randomUUID();
        List<ThrowingCallable> calls = List.of(
                () -> service.drafts(nobody, null, null, 25),
                () -> service.draft(nobody, id),
                () -> service.proposals(nobody, id, null, null, 25),
                () -> service.proposal(nobody, id, id));
        for (ThrowingCallable call : calls) {
            assertThatThrownBy(call).isInstanceOfSatisfying(ReviewException.class,
                    e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.MISSING_ROLE));
        }
        assertThat(reads.lastFetch).as("the port is never reached without a role").isZero();
        assertThatCode(() -> service.drafts(ReviewFakes.publisher("publisher-1"), null, null, 25))
                .doesNotThrowAnyException();
        assertThatCode(() -> service.drafts(reviewer, null, null, 25)).doesNotThrowAnyException();
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_draftPageFetchesOneExtraRowAndPointsNextAtTheLastItem() {
        reads.drafts = List.of(draft(3), draft(2), draft(1));
        DraftKey after = new DraftKey(T0.plusSeconds(10), UUID.randomUUID());

        Page<DraftSummary, DraftKey> page = service.drafts(reviewer, DraftState.DRAFT_PARSED, after, 2);

        assertThat(reads.lastFetch).isEqualTo(3);
        assertThat(reads.lastAfter).isEqualTo(after);
        assertThat(reads.lastFilter).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(page.items()).containsExactly(reads.drafts.get(0), reads.drafts.get(1));
        assertThat(page.next()).isEqualTo(reads.drafts.get(1).key());

        Page<DraftSummary, DraftKey> last = service.drafts(reviewer, null, null, 3);
        assertThat(last.items()).hasSize(3);
        assertThat(last.next()).isNull();
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_limitOutsideOneToOneHundredIsRefused() {
        for (int bad : new int[] {0, -1, 101}) {
            assertThatThrownBy(() -> service.drafts(reviewer, null, null, bad)).as("limit %s", bad)
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> service.proposals(reviewer, UUID.randomUUID(), null, null, bad))
                    .as("limit %s", bad).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatCode(() -> service.drafts(reviewer, null, null, 1)).doesNotThrowAnyException();
        assertThatCode(() -> service.drafts(reviewer, null, null, ReviewReadService.MAX_LIMIT))
                .doesNotThrowAnyException();
        assertThat(ReviewReadService.DEFAULT_LIMIT).isEqualTo(25);
        assertThat(ReviewReadService.MAX_LIMIT).isEqualTo(100);
    }

    @Test
    @Tag("RGW-API-01")
    void RGWAPI01_draftSummaryCountsEveryStatusWithZeroForMissingOnes() {
        DraftSummary summary = draft(0).withCounts(Map.of(ProposalStatus.ACCEPTED, 4L));
        assertThat(summary.proposalCounts()).containsExactly(entry(ProposalStatus.AI_PROPOSED, 0L),
                entry(ProposalStatus.VERIFIER_FAILED, 0L), entry(ProposalStatus.ACCEPTED, 4L),
                entry(ProposalStatus.REJECTED, 0L));
        assertThatThrownBy(() -> summary.proposalCounts().put(ProposalStatus.REJECTED, 1L))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @Tag("RGW-API-02")
    void RGWAPI02_draftDetailCarriesTheLatestValidationAndUnknownDraftIsNotFound() {
        DraftSummary summary = draft(0);
        reads.drafts = List.of(summary);
        DecisionEntry failed = decision("VALIDATE", "FAILED", 1);
        DecisionEntry passed = decision("VALIDATE", "SUCCEEDED", 2);
        DecisionEntry approved = decision("APPROVE", "SUCCEEDED", 3);
        reads.history.put(summary.draftId(), List.of(failed, passed, approved));

        DraftDetail detail = service.draft(reviewer, summary.draftId());

        assertThat(detail.summary()).isEqualTo(summary);
        assertThat(detail.latestValidation()).isEqualTo(passed);
        assertThat(detail.history()).containsExactly(failed, passed, approved);

        DraftSummary fresh = draft(5);
        reads.drafts = List.of(fresh);
        assertThat(service.draft(reviewer, fresh.draftId()).latestValidation()).isNull();
        assertThatThrownBy(() -> service.draft(reviewer, UUID.randomUUID())).isInstanceOfSatisfying(
                ReviewException.class, e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RGW-API-03")
    void RGWAPI03_proposalPagePassesFilterAndCursorAndPropagatesUnknownDraft() {
        UUID draftId = UUID.randomUUID();
        reads.knownDrafts.add(draftId);
        reads.proposals = List.of(proposal("nist:a"), proposal("nist:b"));
        ProposalKey after = new ProposalKey("nist:0", UUID.randomUUID());

        Page<ProposalSummary, ProposalKey> page =
                service.proposals(reviewer, draftId, ProposalStatus.AI_PROPOSED, after, 1);

        assertThat(reads.lastFetch).isEqualTo(2);
        assertThat(reads.lastAfter).isEqualTo(after);
        assertThat(reads.lastFilter).isEqualTo(ProposalStatus.AI_PROPOSED);
        assertThat(page.items()).containsExactly(reads.proposals.get(0));
        assertThat(page.next()).isEqualTo(new ProposalKey("nist:a", reads.proposals.get(0).proposalId()));
        assertThatThrownBy(() -> service.proposals(reviewer, UUID.randomUUID(), null, null, 25))
                .isInstanceOfSatisfying(ReviewException.class,
                        e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    @Test
    @Tag("RGW-API-04")
    void RGWAPI04_proposalDetailIsReturnedOnlyUnderItsOwnDraft() {
        UUID draftId = UUID.randomUUID();
        ProposalDetail detail = new ProposalDetail(UUID.randomUUID(), draftId, "nist:ac-1",
                ProposalStatus.AI_PROPOSED, "{}", "[]", List.of(new CitedUnit("nist:ac-1", "CONTROL", "{}")),
                List.of(), "scripted-model", "rule-proposal.v1", T0);
        reads.details.put(detail.proposalId(), detail);

        assertThat(service.proposal(reviewer, draftId, detail.proposalId())).isEqualTo(detail);
        for (UUID[] ids : new UUID[][] {{UUID.randomUUID(), detail.proposalId()}, {draftId, UUID.randomUUID()}}) {
            assertThatThrownBy(() -> service.proposal(reviewer, ids[0], ids[1])).isInstanceOfSatisfying(
                    ReviewException.class, e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.PROPOSAL_NOT_FOUND));
        }
    }
}
