package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.review.application.port.CarryDecisionRepository;
import io.github.mjh5153.comply.review.application.port.DraftRepository;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardPlan;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Spec §5: the carry-forward view and reviewer decisions. Decisions never change a draft's state. */
@Implements({"RKG-03", "RKG-08"})
public final class CarryForwardService {
    static final String AUDIT_ACTION = "catalog.carry_decision";
    static final String AUDIT_TARGET = "rule_carry_decision";
    private static final Set<DraftState> DECIDABLE = EnumSet.of(DraftState.DRAFT_PARSED, DraftState.DRAFT_AI_PROPOSED);

    private final DraftRepository drafts;
    private final CarryDecisionRepository decisions;
    private final Clock clock;

    public CarryForwardService(DraftRepository drafts, CarryDecisionRepository decisions, Clock clock) {
        this.drafts = Objects.requireNonNull(drafts, "drafts");
        this.decisions = Objects.requireNonNull(decisions, "decisions");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public CarryForwardView view(ReviewActor actor, UUID draftId) {
        actor.requireReader();
        DraftSnapshot draft = load(draftId);
        CarryForwardPlan plan = plan(draft);
        return new CarryForwardView(decisions.currentCatalogVersionId().orElse(null), plan.counts(),
                items(plan.pending()), items(plan.decided()));
    }

    /** Role, then existence, then state, then pending, then base, then the race (as proposal decisions). */
    public CarryDecision decide(ReviewActor actor, UUID draftId, CarryCommand command) {
        Objects.requireNonNull(command, "command");
        actor.require(ReviewAction.DECIDE_CARRY);
        DraftSnapshot draft = load(draftId);
        if (!DECIDABLE.contains(draft.state())) {
            throw new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION);
        }
        CarryUnit unit = plan(draft).decisionUnits().stream()
                .filter(u -> u.unitLocator().equals(command.unitLocator())).findFirst()
                .orElseThrow(() -> new ReviewException(ReviewErrorCode.CARRY_NOT_PENDING));
        if (!unit.baseRule().ruleId().equals(command.baseRuleId()) || !unit.baseHash().equals(command.baseHash())) {
            throw new ReviewException(ReviewErrorCode.CARRY_BASE_CHANGED);
        }
        // PostgreSQL keeps microseconds; truncating here makes the returned decision equal the stored one.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        CarryDecision decision = new CarryDecision(UUID.randomUUID(), draftId, command.unitLocator(),
                command.baseRuleId(), unit.baseRule().proposalId(), command.baseHash(), command.choice(),
                command.reason(), actor.subjectRef(),
                new RecordedInstant(now));
        AuditEvent event = new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), AUDIT_ACTION,
                AUDIT_TARGET, draftId.toString(), decision.decisionId().toString(), AuditOutcome.SUCCEEDED, now, null);
        if (!decisions.record(decision, event, draft.version())) {
            throw new ReviewException(ReviewErrorCode.CONCURRENT_UPDATE);
        }
        return decision;
    }

    private DraftSnapshot load(UUID draftId) {
        return drafts.snapshot(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
    }

    private CarryForwardPlan plan(DraftSnapshot draft) {
        return CarryForwardPlan.of(drafts.carryForwardInputs(draft.draftId(), draft.run(), drafts.currentMembers()));
    }

    /** Pending lists are small (a draft's changed units), so one lookup per unit and run is acceptable. */
    private List<CarryItem> items(List<CarryUnit> units) {
        List<CarryItem> items = new ArrayList<>();
        for (CarryUnit u : units) {
            String locator = u.unitLocator();
            String oldBody = decisions.unitBodies(u.baseRule().runId(), List.of(locator)).get(locator);
            String newBody = decisions.unitBodies(u.newUnitRunId(), List.of(locator)).get(locator);
            items.add(new CarryItem(u, oldBody, newBody));
        }
        return items;
    }
}
