package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.review.domain.UnitCheck;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-07", "AGT-05", "DATA-18", "RKG-03"})
class ReviewServiceTest {
    final ReviewFakes.Store store = new ReviewFakes.Store();
    final ReviewService service = new ReviewService(store, store, ReviewFakes.DIRECT, ReviewFakes.CLOCK);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");

    static void assertCode(ThrowingCallable call, ReviewErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ReviewException.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    @Test
    @Tag("FR-07")
    @Tag("AGT-05")
    void FR07_AGT05_approveMovesValidatedToHumanApprovedAndRecordsTheApprover() {
        UUID draft = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));

        assertCode(() -> service.approve(draft, reviewer), ReviewErrorCode.ILLEGAL_TRANSITION);
        ReviewResult validated = service.validate(draft, reviewer);
        assertThat(validated.state()).isEqualTo(DraftState.VALIDATED);
        assertThat(validated.version()).isEqualTo(1);
        assertThat(validated.outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);

        ReviewResult approved = service.approve(draft, reviewer);
        assertThat(approved.state()).isEqualTo(DraftState.HUMAN_APPROVED);
        assertThat(approved.version()).isEqualTo(2);
        assertThat(store.approverOf(draft)).contains("reviewer-1");
        assertThat(store.decisions).extracting(ReviewDecision::action)
                .containsExactly(ReviewAction.VALIDATE, ReviewAction.APPROVE);
        assertThat(store.decisions).allSatisfy(d -> assertThat(d.role()).isEqualTo(ReviewRole.CATALOG_REVIEWER));

        assertCode(() -> service.approve(UUID.randomUUID(), reviewer), ReviewErrorCode.DRAFT_NOT_FOUND);
        assertCode(() -> service.approve(draft, ReviewFakes.publisher("p")), ReviewErrorCode.MISSING_ROLE);
    }

    @Test
    @Tag("RKG-03")
    void RKG03_validationFailsWithCarryDecisionMissingWhenAChangedRuleHasNoDecision() {
        MemberRun run = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a');
        UUID draft = store.addClean(run);
        store.carry = new CarryForwardInputs(run.runId(), List.of(new CatalogUnit("a/1", UUID.randomUUID(),
                ContentHash.of(new byte[] {1}))), List.of(new CatalogUnit("a/1", run.runId(),
                ContentHash.of(new byte[] {2}))), List.of(new BaseRule(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), "a/1", "{}", ContentHash.of(new byte[] {3}), List.of("a/1"))), List.of(), List.of());

        ReviewResult r = service.validate(draft, reviewer);

        assertThat(r.outcome()).isEqualTo(ReviewOutcome.FAILED);
        assertThat(r.findings()).containsExactly(FindingCode.CARRY_DECISION_MISSING);
    }

    @Test
    @Tag("FR-07")
    @Tag("DATA-18")
    void FR07_DATA18_aFailedValidationRecordsFindingsAndLeavesTheDraftWhereItWas() {
        UUID draft = store.add(DraftState.DRAFT_PARSED, ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'), false,
                new UnitCheck("nist:ac-1", null, true));

        ReviewResult result = service.validate(draft, reviewer);

        assertThat(result.outcome()).isEqualTo(ReviewOutcome.FAILED);
        assertThat(result.findings()).containsExactly(FindingCode.RUN_NOT_SUCCEEDED);
        assertThat(result.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(store.state(draft)).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(store.decisions).singleElement().satisfies(d -> {
            assertThat(d.outcome()).isEqualTo(ReviewOutcome.FAILED);
            assertThat(d.findings()).containsExactly(FindingCode.RUN_NOT_SUCCEEDED);
        });
    }

    @Test
    @Tag("FR-07")
    @Tag("DATA-18")
    void FR07_DATA18_rejectNeedsAFixedReasonAndIsTerminal() {
        UUID draft = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));

        assertThatThrownBy(() -> service.reject(draft, reviewer, null)).isInstanceOf(NullPointerException.class);
        ReviewResult rejected = service.reject(draft, reviewer, RejectReason.SOURCE_DEFECT);

        assertThat(rejected.state()).isEqualTo(DraftState.REJECTED);
        assertThat(store.decisions).singleElement().satisfies(d -> assertThat(d.reason()).isEqualTo(RejectReason.SOURCE_DEFECT));
        assertCode(() -> service.validate(draft, reviewer), ReviewErrorCode.ILLEGAL_TRANSITION);
    }

    @Test
    @Tag("FR-07")
    void FR07_aLostCompareAndSetIsAConcurrentUpdateAndRecordsNothing() {
        UUID draft = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        store.loseNextCompareAndSet = true;

        assertCode(() -> service.validate(draft, reviewer), ReviewErrorCode.CONCURRENT_UPDATE);
        assertThat(store.decisions).isEmpty();
        assertThat(store.state(draft)).isEqualTo(DraftState.DRAFT_PARSED);
    }
}
