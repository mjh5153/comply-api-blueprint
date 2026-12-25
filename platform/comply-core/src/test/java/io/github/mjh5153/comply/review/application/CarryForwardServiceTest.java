package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.review.application.port.CarryDecisionRepository;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-03", "RKG-08"})
class CarryForwardServiceTest {
    static final ReviewActor REVIEWER = new ReviewActor("rev", Set.of(ReviewRole.CATALOG_REVIEWER));
    static final ReviewActor PUBLISHER = new ReviewActor("pub", Set.of(ReviewRole.CATALOG_PUBLISHER));
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-24T10:00:00.123456789Z"), ZoneOffset.UTC);

    final ReviewFakes.Store drafts = new ReviewFakes.Store();
    final List<CarryDecision> recorded = new ArrayList<>();
    final List<AuditEvent> audited = new ArrayList<>();
    final List<Long> expectedVersions = new ArrayList<>();
    boolean loseRace;
    final CarryDecisionRepository repo = new CarryDecisionRepository() {
        @Override
        public boolean record(CarryDecision d, AuditEvent e, long expectedDraftVersion) {
            if (loseRace) {
                return false;
            }
            recorded.add(d);
            audited.add(e);
            expectedVersions.add(expectedDraftVersion);
            return true;
        }

        @Override
        public Map<String, String> unitBodies(UUID runId, Collection<String> locators) {
            Map<String, String> m = new HashMap<>();
            locators.forEach(l -> m.put(l, "{\"run\":\"" + runId + "\"}"));
            return m;
        }

        @Override
        public Optional<String> currentCatalogVersionId() {
            return Optional.of("catalog_2026_12_24_1");
        }
    };
    final CarryForwardService service = new CarryForwardService(drafts, repo, CLOCK);

    /** Arranges one DRAFT_PARSED draft whose a/1 changed against a base rule; returns its id. */
    UUID changedDraft() {
        UUID draftId = drafts.addParsedDraft();
        UUID run = drafts.snapshot(draftId).orElseThrow().run().runId();
        drafts.carry = new CarryForwardInputs(run,
                List.of(new CatalogUnit("a/1", UUID.randomUUID(), ContentHash.of(new byte[] {1}))),
                List.of(new CatalogUnit("a/1", run, ContentHash.of(new byte[] {2}))),
                List.of(new BaseRule(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), "a/1", "{}",
                        ContentHash.of(new byte[] {3}), List.of("a/1"))), List.of(), List.of());
        return draftId;
    }

    CarryCommand keep(CarryUnit u) {
        return new CarryCommand(u.unitLocator(), u.baseRule().ruleId(), u.baseHash(), CarryChoice.KEEP,
                CarryReason.EDITORIAL_ONLY);
    }

    @Test
    @Tag("RKG-08")
    void RKG08_viewListsThePendingUnitWithBothBodies() {
        UUID draftId = changedDraft();
        CarryForwardView v = service.view(PUBLISHER, draftId);
        assertThat(v.baseCatalogVersionId()).isEqualTo("catalog_2026_12_24_1");
        assertThat(v.pending()).singleElement().satisfies(i -> {
            assertThat(i.unit().unitLocator()).isEqualTo("a/1");
            assertThat(i.oldBodyJson()).contains(i.unit().baseRule().runId().toString());
            assertThat(i.newBodyJson()).contains(i.unit().newUnitRunId().toString());
        });
        assertThat(v.decided()).isEmpty();
        assertThat(v.counts().carriedByDecision()).isZero();
    }

    @Test
    @Tag("RKG-08")
    void RKG08_viewNeedsACatalogRoleAndAnExistingDraft() {
        UUID draftId = changedDraft();
        ReviewActor nobody = new ReviewActor("x", Set.of());
        assertThatThrownBy(() -> service.view(nobody, draftId))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.MISSING_ROLE);
        assertThatThrownBy(() -> service.view(REVIEWER, UUID.randomUUID()))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND);
    }

    @Test
    @Tag("RKG-03")
    void RKG03_decideRecordsADecisionAndAnAuditEvent() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();

        CarryDecision d = service.decide(REVIEWER, draftId, keep(u));

        assertThat(recorded).containsExactly(d);
        assertThat(expectedVersions).containsExactly(drafts.snapshot(draftId).orElseThrow().version());
        assertThat(d.draftId()).isEqualTo(draftId);
        assertThat(d.unitLocator()).isEqualTo("a/1");
        assertThat(d.baseRuleId()).isEqualTo(u.baseRule().ruleId());
        assertThat(d.baseProposalId()).isEqualTo(u.baseRule().proposalId());
        assertThat(d.choice()).isEqualTo(CarryChoice.KEEP);
        assertThat(d.subjectRef()).isEqualTo("rev");
        // PostgreSQL keeps microseconds: the in-memory value equals the stored one.
        assertThat(d.decidedAt().value()).isEqualTo(Instant.parse("2026-12-24T10:00:00.123456Z"));
        assertThat(audited).singleElement().satisfies(e -> {
            assertThat(e.action()).isEqualTo("catalog.carry_decision");
            assertThat(e.targetType()).isEqualTo("rule_carry_decision");
            assertThat(e.targetRef()).isEqualTo(draftId.toString());
            assertThat(e.targetVersion()).isEqualTo(d.decisionId().toString());
            assertThat(e.scope()).isEqualTo(Scope.sharedCatalog());
            assertThat(e.actorRef()).isEqualTo("rev");
            assertThat(e.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
        });
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aRecordedDecisionMovesTheUnitToDecided() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();
        CarryDecision d = service.decide(REVIEWER, draftId, keep(u));
        CarryForwardInputs in = drafts.carry;
        drafts.carry = new CarryForwardInputs(in.newRunId(), in.oldCatalog(), in.newCatalog(), in.baseRules(),
                in.accepted(), List.of(d));

        CarryForwardView v = service.view(REVIEWER, draftId);

        assertThat(v.pending()).isEmpty();
        assertThat(v.decided()).singleElement().satisfies(i -> assertThat(i.unit().effective()).isEqualTo(d));
        assertThat(v.counts().carriedByDecision()).isEqualTo(1);
    }

    @Test
    @Tag("RKG-08")
    void RKG08_aStaleHashIsCarryBaseChangedAndAnUnknownLocatorIsCarryNotPending() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();

        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, new CarryCommand("a/1", u.baseRule().ruleId(),
                ContentHash.of(new byte[] {9}), CarryChoice.KEEP, CarryReason.OTHER)))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.CARRY_BASE_CHANGED);
        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, new CarryCommand("a/1", UUID.randomUUID(),
                u.baseHash(), CarryChoice.KEEP, CarryReason.OTHER)))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.CARRY_BASE_CHANGED);
        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, new CarryCommand("z/9", u.baseRule().ruleId(),
                u.baseHash(), CarryChoice.KEEP, CarryReason.OTHER)))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.CARRY_NOT_PENDING);
        assertThat(recorded).isEmpty();
    }

    @Test
    @Tag("RKG-08")
    void RKG08_aPublisherCannotDecideAndAnApprovedDraftIsAnIllegalTransition() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();
        CarryCommand keep = keep(u);

        assertThatThrownBy(() -> service.decide(PUBLISHER, draftId, keep))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.MISSING_ROLE);
        assertThatThrownBy(() -> service.decide(REVIEWER, UUID.randomUUID(), keep))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.DRAFT_NOT_FOUND);
        drafts.setState(draftId, DraftState.HUMAN_APPROVED);
        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, keep))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.ILLEGAL_TRANSITION);
        drafts.setState(draftId, DraftState.DRAFT_AI_PROPOSED);
        assertThat(service.decide(REVIEWER, draftId, keep)).isNotNull();
    }

    @Test
    @Tag("RKG-08")
    void RKG08_aDraftThatMovedMeanwhileIsAConcurrentUpdate() {
        UUID draftId = changedDraft();
        CarryUnit u = service.view(REVIEWER, draftId).pending().get(0).unit();
        loseRace = true;

        assertThatThrownBy(() -> service.decide(REVIEWER, draftId, keep(u)))
                .extracting(e -> ((ReviewException) e).code()).isEqualTo(ReviewErrorCode.CONCURRENT_UPDATE);
    }
}
