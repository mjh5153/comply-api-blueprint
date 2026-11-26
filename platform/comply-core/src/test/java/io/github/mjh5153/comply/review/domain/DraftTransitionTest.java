package io.github.mjh5153.comply.review.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-07", "AGT-05"})
class DraftTransitionTest {
    @Test
    @Tag("FR-07")
    @Tag("AGT-05")
    void FR07_AGT05_onlyTheReviewPathReachesPublishedAndIllegalMovesThrow() {
        DraftTransition.require(DraftState.DRAFT_PARSED, DraftState.VALIDATED);
        DraftTransition.require(DraftState.VALIDATED, DraftState.HUMAN_APPROVED);
        DraftTransition.require(DraftState.HUMAN_APPROVED, DraftState.PUBLISHED);
        for (DraftState pre : List.of(DraftState.DRAFT_PARSED, DraftState.VALIDATED, DraftState.HUMAN_APPROVED)) {
            DraftTransition.require(pre, DraftState.REJECTED);
        }
        for (DraftState from : DraftState.values()) {
            for (DraftState to : DraftState.values()) {
                if (from.canMoveTo(to)) {
                    continue;
                }
                assertThatThrownBy(() -> DraftTransition.require(from, to))
                        .isInstanceOfSatisfying(ReviewException.class,
                                e -> assertThat(e.code()).isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION));
            }
        }
        assertThat(DraftState.DRAFT_PARSED.canMoveTo(DraftState.PUBLISHED)).isFalse();
        assertThat(DraftState.VALIDATED.canMoveTo(DraftState.PUBLISHED)).isFalse();
        assertThat(DraftState.REJECTED.isTerminal()).isTrue();
    }

    @Test
    @Tag("FR-07")
    void FR07_reviewExceptionsCarryTheCodeOnly() {
        ReviewException e = new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE, new IllegalStateException("secret text"));
        assertThat(e.getMessage()).isEqualTo("CONCURRENT_UPDATE");
        assertThat(ReviewAction.PUBLISH.requiredRole()).isEqualTo(ReviewRole.CATALOG_PUBLISHER);
        assertThat(List.of(ReviewAction.VALIDATE, ReviewAction.APPROVE, ReviewAction.REJECT))
                .allSatisfy(a -> assertThat(a.requiredRole()).isEqualTo(ReviewRole.CATALOG_REVIEWER));
    }
}
