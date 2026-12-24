package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.application.port.DraftRepository;
import io.github.mjh5153.comply.review.application.port.ReviewDecisionRepository;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.CarryForwardPlan;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.DraftTransition;
import io.github.mjh5153.comply.review.domain.DraftValidator;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.RejectReason;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Validate, approve and reject: human-only, one review record per action (FR-07, AGT-05, DATA-18). */
@Implements({"FR-07", "AGT-05", "DATA-18", "NORM-16", "RKG-03", "RKG-05"})
public final class ReviewService {
    private final DraftRepository drafts;
    private final ReviewDecisionRepository decisions;
    private final ReviewTelemetry telemetry;
    private final Clock clock;

    public ReviewService(DraftRepository drafts, ReviewDecisionRepository decisions, ReviewTelemetry telemetry, Clock clock) {
        this.drafts = drafts;
        this.decisions = decisions;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    public ReviewResult validate(UUID draftId, ReviewActor actor) {
        return telemetry.observe(ReviewAction.VALIDATE, draftId, actor.subjectRef(), null, () -> {
            actor.require(ReviewAction.VALIDATE);
            DraftSnapshot draft = load(draftId);
            DraftTransition.require(draft.state(), DraftState.VALIDATED);
            List<MemberRun> current = drafts.currentMembers();
            EnumSet<FindingCode> all = EnumSet.noneOf(FindingCode.class);
            all.addAll(DraftValidator.check(draft, current));
            all.addAll(CarryForwardPlan.of(drafts.carryForwardInputs(draftId, draft.run(), current)).findings());
            List<FindingCode> findings = List.copyOf(all);
            if (!findings.isEmpty()) {
                decisions.record(decision(draftId, ReviewAction.VALIDATE, ReviewOutcome.FAILED, actor, null, findings));
                return new ReviewResult(draftId, draft.state(), draft.version(), ReviewOutcome.FAILED, findings, null, null);
            }
            return move(draft, ReviewAction.VALIDATE, actor, null, DraftState.VALIDATED);
        });
    }

    public ReviewResult approve(UUID draftId, ReviewActor actor) {
        return telemetry.observe(ReviewAction.APPROVE, draftId, actor.subjectRef(), null, () -> {
            actor.require(ReviewAction.APPROVE);
            DraftSnapshot draft = load(draftId);
            DraftTransition.require(draft.state(), DraftState.HUMAN_APPROVED);
            return move(draft, ReviewAction.APPROVE, actor, null, DraftState.HUMAN_APPROVED);
        });
    }

    public ReviewResult reject(UUID draftId, ReviewActor actor, RejectReason reason) {
        Objects.requireNonNull(reason, "reason");
        return telemetry.observe(ReviewAction.REJECT, draftId, actor.subjectRef(), reason, () -> {
            actor.require(ReviewAction.REJECT);
            DraftSnapshot draft = load(draftId);
            DraftTransition.require(draft.state(), DraftState.REJECTED);
            return move(draft, ReviewAction.REJECT, actor, reason, DraftState.REJECTED);
        });
    }

    private DraftSnapshot load(UUID draftId) {
        return drafts.snapshot(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    private ReviewResult move(DraftSnapshot draft, ReviewAction action, ReviewActor actor, RejectReason reason, DraftState to) {
        ReviewDecision decision = decision(draft.draftId(), action, ReviewOutcome.SUCCEEDED, actor, reason, List.of());
        if (!decisions.decide(decision, draft.version(), draft.state(), to)) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return new ReviewResult(draft.draftId(), to, draft.version() + 1, ReviewOutcome.SUCCEEDED, List.of(), null, null);
    }

    private ReviewDecision decision(UUID draftId, ReviewAction action, ReviewOutcome outcome, ReviewActor actor,
                                    RejectReason reason, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), draftId, action, outcome, actor.subjectRef(), action.requiredRole(),
                RecordedInstant.now(clock), reason, findings, null);
    }
}
