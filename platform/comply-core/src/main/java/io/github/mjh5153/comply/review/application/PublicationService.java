package io.github.mjh5153.comply.review.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.review.application.port.PublicationRepository;
import io.github.mjh5153.comply.review.application.port.PublicationTx;
import io.github.mjh5153.comply.review.application.port.ReviewTelemetry;
import io.github.mjh5153.comply.review.domain.CarryForwardPlan;
import io.github.mjh5153.comply.review.domain.CatalogMembership;
import io.github.mjh5153.comply.review.domain.CatalogVersion;
import io.github.mjh5153.comply.review.domain.CatalogVersionStatus;
import io.github.mjh5153.comply.review.domain.CatalogDiff;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffInputs;
import io.github.mjh5153.comply.review.domain.DiffOrigin;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.DraftTransition;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.review.domain.RulesetVersion;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

/**
 * Spec §4: one transaction that re-verifies the draft, creates immutable catalog and ruleset versions, writes the
 * audit event, appends statuses and advances the current pointer, or changes nothing. Carry-forward (RKG-0): the
 * ruleset is {@code CarryForwardPlan}'s rules; any plan finding refuses the publication. A stale copy member is dropped
 * from the new version, with one catalog.copy_dropped audit event each (RKG-0b). The diff against the replaced version
 * is computed and stored in the same transaction (RKG-16).
 */
@Implements({"NORM-15", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "ING-19", "INV-03", "AC-06", "SCAN-23", "AGT-05",
        "FR-07", "TF-12", "AGT-22", "AC-05", "RKG-01", "RKG-03", "RKG-14", "RKG-16"})
public final class PublicationService {
    static final String AUDIT_ACTION = "catalog.publish";
    static final String AUDIT_TARGET = "catalog_version";
    static final String COPY_DROPPED_ACTION = "catalog.copy_dropped";
    static final String COPY_DROPPED_TARGET = "run";

    private final PublicationRepository repository;
    private final ReviewTelemetry telemetry;
    private final Clock clock;

    public PublicationService(PublicationRepository repository, ReviewTelemetry telemetry, Clock clock) {
        this.repository = repository;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    public ReviewResult publish(UUID draftId, ReviewActor actor) {
        return telemetry.observe(ReviewAction.PUBLISH, draftId, actor.subjectRef(), null, () -> {
            actor.require(ReviewAction.PUBLISH);
            return repository.inTransaction(tx -> publishIn(tx, draftId, actor));
        });
    }

    private ReviewResult publishIn(PublicationTx tx, UUID draftId, ReviewActor actor) {
        LockedDraft draft = tx.lockDraft(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.DRAFT_NOT_FOUND));
        DraftTransition.require(draft.state(), DraftState.PUBLISHED);
        String approver = tx.approverOf(draftId).orElseThrow(() -> new ReviewException(ReviewErrorCode.ILLEGAL_TRANSITION));
        if (approver.equals(actor.subjectRef())) {
            throw new ReviewException(ReviewErrorCode.SEPARATION_OF_DUTIES);
        }

        RunRecord run = tx.run(draft.runId());
        CurrentPointer pointer = tx.currentPointer();
        List<MemberRun> current = pointer.catalogVersionId() == null ? List.of() : tx.membersOf(pointer.catalogVersionId());
        if (!run.succeeded() || tx.storedUnitCount(draft.runId()) != run.recordedUnitCount()
                || CatalogMembership.conflicts(current, run.run()) || CatalogMembership.stale(current, run.run())) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }
        if (tx.undecidedProposals(draftId) > 0) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }
        CarryForwardPlan plan = CarryForwardPlan.of(tx.carryForwardInputs(draftId, run.run(), current));
        if (!plan.findings().isEmpty()) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }

        // Microseconds: the stored diff header carries this instant, and PostgreSQL keeps no finer precision (RKG-16).
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        RecordedInstant at = new RecordedInstant(now);
        LocalDate day = now.atOffset(ZoneOffset.UTC).toLocalDate();
        // RKG-0b: a stale copy member (not this draft's run; that would be STALE_COPY above) leaves the new version.
        List<UUID> members = CatalogMembership.next(current, run.run()).stream()
                .filter(id -> !plan.droppedCopyRuns().contains(id)).toList();
        CatalogVersion catalog = new CatalogVersion(CatalogVersionId.on(day, tx.nextCatalogSequence(day)), draftId,
                pointer.catalogVersionId(), members, actor.subjectRef(), at, Scope.sharedCatalog());
        RulesetVersion ruleset = RulesetVersion.forRules(catalog, plan.rules().size());

        tx.insertCatalogVersion(catalog);
        tx.insertMembers(catalog);
        tx.insertRulesetVersion(ruleset);
        tx.insertRules(ruleset.id(), plan.rules(), at);
        // RKG-16: the diff against the version this publication replaces, in the same transaction.
        DiffSide before = pointer.catalogVersionId() == null ? DiffSide.EMPTY
                : tx.diffSide(current.stream().map(MemberRun::runId).toList());
        List<DiffRule> beforeRules = pointer.catalogVersionId() == null ? List.of()
                : tx.diffRules(RulesetVersionId.boundTo(pointer.catalogVersionId()));
        DiffResult diff = CatalogDiff.compute(new DiffInputs(before, tx.diffSide(members), beforeRules,
                plan.rules().stream().map(DiffRule::planned).toList(), false, now));
        tx.insertDiff(new DiffHeader(UUID.randomUUID(), catalog.id(), pointer.catalogVersionId(), ruleset.id(),
                pointer.catalogVersionId() == null ? null : RulesetVersionId.boundTo(pointer.catalogVersionId()),
                DiffOrigin.PUBLISH, now), diff);
        tx.audit(new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), AUDIT_ACTION, AUDIT_TARGET,
                catalog.id().value(), ruleset.id().value(), AuditOutcome.SUCCEEDED, now, null));
        for (UUID dropped : plan.droppedCopyRuns()) {
            tx.audit(new AuditEvent(UUID.randomUUID(), Scope.sharedCatalog(), actor.subjectRef(), COPY_DROPPED_ACTION,
                    COPY_DROPPED_TARGET, dropped.toString(), catalog.id().value(), AuditOutcome.SUCCEEDED, now, null));
        }
        if (pointer.catalogVersionId() != null) {
            tx.appendStatus(pointer.catalogVersionId(), CatalogVersionStatus.SUPERSEDED, at);
        }
        tx.appendStatus(catalog.id(), CatalogVersionStatus.PUBLISHED, at);
        if (!tx.casPointer(pointer.version(), catalog.id(), ruleset.id())) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }
        if (!tx.casDraft(draftId, draft.version(), DraftState.HUMAN_APPROVED, DraftState.PUBLISHED)) {
            throw new ReviewException(ReviewErrorCode.PUBLICATION_CONFLICT);
        }
        tx.insertDecision(new ReviewDecision(UUID.randomUUID(), draftId, ReviewAction.PUBLISH, ReviewOutcome.SUCCEEDED,
                actor.subjectRef(), ReviewRole.CATALOG_PUBLISHER, at, null, List.of(), null));
        return new ReviewResult(draftId, DraftState.PUBLISHED, draft.version() + 1, ReviewOutcome.SUCCEEDED, List.of(),
                catalog.id(), ruleset.id(), plan.counts());
    }
}
