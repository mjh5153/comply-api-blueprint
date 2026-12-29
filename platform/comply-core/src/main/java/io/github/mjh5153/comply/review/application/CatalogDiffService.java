package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.CatalogDiffReadRepository;
import io.github.mjh5153.comply.review.application.port.DraftRepository;
import io.github.mjh5153.comply.review.domain.CarryForwardPlan;
import io.github.mjh5153.comply.review.domain.CatalogDiff;
import io.github.mjh5153.comply.review.domain.CatalogMembership;
import io.github.mjh5153.comply.review.domain.DiffInputs;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Spec §8: the read-only diff preview of a draft and the stored diff of a published version (RKG-22). */
@Implements({"RKG-22"})
public final class CatalogDiffService {
    private static final Set<DraftState> PREVIEWABLE = EnumSet.of(DraftState.DRAFT_PARSED,
            DraftState.DRAFT_AI_PROPOSED, DraftState.VALIDATED, DraftState.HUMAN_APPROVED);

    private final DraftRepository drafts;
    private final CatalogDiffReadRepository diffs;
    private final Clock clock;

    public CatalogDiffService(DraftRepository drafts, CatalogDiffReadRepository diffs, Clock clock) {
        this.drafts = Objects.requireNonNull(drafts, "drafts");
        this.diffs = Objects.requireNonNull(diffs, "diffs");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Computed exactly as publication would; with plan findings the rule diff is omitted, the unit diff is not. */
    public DiffPreview preview(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSnapshot draft = drafts.snapshot(draftId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        if (!PREVIEWABLE.contains(draft.state())) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
        List<MemberRun> current = drafts.currentMembers();
        CarryForwardPlan plan = CarryForwardPlan.of(drafts.carryForwardInputs(draftId, draft.run(), current));
        List<UUID> next = CatalogMembership.next(current, draft.run()).stream()
                .filter(id -> !plan.droppedCopyRuns().contains(id)).toList();
        CatalogVersionId against = diffs.currentCatalog().orElse(null);
        DiffSide before = against == null ? DiffSide.EMPTY
                : diffs.side(current.stream().map(MemberRun::runId).toList());
        boolean rules = plan.findings().isEmpty();
        List<DiffRule> beforeRules = against == null || !rules ? List.of()
                : diffs.rules(RulesetVersionId.boundTo(against));
        List<DiffRule> afterRules = rules ? plan.rules().stream().map(DiffRule::planned).toList() : List.of();
        DiffResult result = CatalogDiff.compute(new DiffInputs(before, diffs.side(next), beforeRules, afterRules,
                false, clock.instant()));
        return new DiffPreview(against, result, plan.findings(), rules);
    }

    public StoredDiff stored(ReviewActor actor, CatalogVersionId id) {
        actor.requireReader();
        return diffs.stored(id).orElseThrow(() -> new ReviewException(ReviewErrorCode.DIFF_NOT_FOUND));
    }
}
