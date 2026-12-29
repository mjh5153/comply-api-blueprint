package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffOrigin;
import io.github.mjh5153.comply.shared.domain.Scope;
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
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.StoredDiff;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Spec §8: the read-only diff preview of a draft and the stored diff of a published version (RKG-22). */
@Implements({"RKG-22", "RKG-23"})
public final class CatalogDiffService {
    private static final Set<DraftState> PREVIEWABLE = EnumSet.of(DraftState.DRAFT_PARSED,
            DraftState.DRAFT_AI_PROPOSED, DraftState.VALIDATED, DraftState.HUMAN_APPROVED);

    static final String BACKFILL_ACTION = "catalog.diff_backfill";
    static final String BACKFILL_TARGET = "catalog_diff";

    private final DraftRepository drafts;
    private final PublicationRepository publication;
    private final CatalogDiffReadRepository diffs;
    private final Clock clock;

    public CatalogDiffService(DraftRepository drafts, CatalogDiffReadRepository diffs,
                              PublicationRepository publication, Clock clock) {
        this.drafts = Objects.requireNonNull(drafts, "drafts");
        this.publication = Objects.requireNonNull(publication, "publication");
        this.diffs = Objects.requireNonNull(diffs, "diffs");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Computed exactly as publication would; with plan findings the rule diff is omitted, the unit diff is not. */
    public DiffPreview preview(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSnapshot draft = drafts.snapshot(draftId)
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        if (!PREVIEWABLE.contains(draft.state())) {
            // Spec §9: a published draft's refusal names the version it produced.
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION, draft.state() == DraftState.PUBLISHED
                    ? diffs.publishedVersionOf(draftId).orElse(null) : null);
        }
        // The reads below are separate transactions: the pointer is read first and again last, and a publication
        // landing in between would mix two catalogs, so it is refused (the caller retries).
        CatalogVersionId against = diffs.currentCatalog().orElse(null);
        List<MemberRun> current = drafts.currentMembers();
        CarryForwardPlan plan = CarryForwardPlan.of(drafts.carryForwardInputs(draftId, draft.run(), current));
        List<UUID> next = CatalogMembership.next(current, draft.run()).stream()
                .filter(id -> !plan.droppedCopyRuns().contains(id)).toList();
        DiffSide before = against == null ? DiffSide.EMPTY
                : diffs.side(current.stream().map(MemberRun::runId).toList());
        boolean rules = plan.findings().isEmpty();
        List<DiffRule> beforeRules = against == null || !rules ? List.of()
                : diffs.rules(RulesetVersionId.boundTo(against));
        List<DiffRule> afterRules = rules ? plan.rules().stream().map(DiffRule::planned).toList() : List.of();
        // Microseconds, as publication stamps its diff.
        DiffResult result = CatalogDiff.compute(new DiffInputs(before, diffs.side(next), beforeRules, afterRules,
                false, clock.instant().truncatedTo(ChronoUnit.MICROS)));
        if (!Objects.equals(against, diffs.currentCatalog().orElse(null))) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return new DiffPreview(against, result, plan.findings(), rules);
    }

    public StoredDiff stored(ReviewActor actor, CatalogVersionId id) {
        actor.requireReader();
        return diffs.stored(id).orElseThrow(() -> new ReviewException(ReviewErrorCode.DIFF_NOT_FOUND));
    }

    /**
     * Writes the missing diffs, oldest version first, in one publisher transaction; versions that have a diff are
     * skipped, so a re-run writes none. Backfilled diffs are stamped with the backfill time, so FUTURE_EFFECTIVE is
     * judged as of the backfill. Returns the number written.
     */
    public int backfill(ReviewActor actor) {
        actor.require(ReviewAction.PUBLISH);
        return publication.inTransaction(tx -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
            int written = 0;
            CatalogVersionId newest = null;
            for (VersionToBackfill v : tx.versionsWithoutDiff()) {
                DiffSide before = v.previous() == null ? DiffSide.EMPTY : tx.diffSide(tx.memberRunIds(v.previous()));
                List<DiffRule> beforeRules = v.previous() == null ? List.of()
                        : tx.diffRules(RulesetVersionId.boundTo(v.previous()));
                DiffResult r = CatalogDiff.compute(new DiffInputs(before, tx.diffSide(tx.memberRunIds(v.id())),
                        beforeRules, tx.diffRules(RulesetVersionId.boundTo(v.id())), v.legacyRules(), now));
                tx.insertDiff(new DiffHeader(UUID.randomUUID(), v.id(), v.previous(), RulesetVersionId.boundTo(v.id()),
                        v.previous() == null ? null : RulesetVersionId.boundTo(v.previous()), DiffOrigin.BACKFILL, now),
                        r);
                written++;
                newest = v.id();
            }
            tx.audit(new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), BACKFILL_ACTION,
                    BACKFILL_TARGET, newest == null ? "none" : newest.value(), String.valueOf(written),
                    AuditOutcome.SUCCEEDED, now, null));
            return written;
        });
    }
}
