package io.github.mjh5153.comply.review.application;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditOutcome;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CatalogUnit;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.PlannedRule;
import io.github.mjh5153.comply.review.domain.ProposalCheck;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewRole;
import io.github.mjh5153.comply.review.domain.RuleOrigin;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-05", "FR-07", "SCAN-23", "NORM-16", "NORM-17", "NORM-18", "NORM-19", "ING-19", "AC-05",
        "RKG-03", "RKG-14", "RKG-16"})
class PublicationServiceTest {
    final ReviewFakes.Store store = new ReviewFakes.Store();
    final ReviewService review = new ReviewService(store, store, ReviewFakes.DIRECT, ReviewFakes.CLOCK);
    final PublicationService publication = new PublicationService(store, ReviewFakes.DIRECT, ReviewFakes.CLOCK);
    final ReviewActor reviewer = ReviewFakes.reviewer("reviewer-1");
    final ReviewActor publisher = ReviewFakes.publisher("publisher-1");

    UUID approved(MemberRun run) {
        UUID draft = store.addClean(run);
        review.validate(draft, reviewer);
        review.approve(draft, reviewer);
        return draft;
    }

    @Test
    @Tag("AGT-05")
    @Tag("FR-07")
    void AGT05_FR07_onlyAHumanApprovedDraftCanBePublished() {
        UUID parsed = store.addClean(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        ReviewServiceTest.assertCode(() -> publication.publish(parsed, publisher), ReviewErrorCode.ILLEGAL_TRANSITION);
        review.validate(parsed, reviewer);
        ReviewServiceTest.assertCode(() -> publication.publish(parsed, publisher), ReviewErrorCode.ILLEGAL_TRANSITION);
        ReviewServiceTest.assertCode(() -> publication.publish(UUID.randomUUID(), publisher), ReviewErrorCode.DRAFT_NOT_FOUND);
        ReviewServiceTest.assertCode(() -> publication.publish(parsed, reviewer), ReviewErrorCode.MISSING_ROLE);
        assertThat(store.catalogs).isEmpty();
    }

    @Test
    @Tag("SCAN-23")
    void SCAN23_theApproverCannotPublishTheDraftTheyApproved() {
        UUID draft = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        ReviewActor both = new ReviewActor("reviewer-1", Set.of(ReviewRole.CATALOG_REVIEWER, ReviewRole.CATALOG_PUBLISHER));

        ReviewServiceTest.assertCode(() -> publication.publish(draft, both), ReviewErrorCode.SEPARATION_OF_DUTIES);
        assertThat(store.catalogs).isEmpty();
        assertThat(store.state(draft)).isEqualTo(DraftState.HUMAN_APPROVED);
    }

    @Test
    @Tag("NORM-16")
    void NORM16_publishReverifiesTheRunAndItsStoredUnits() {
        UUID draft = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        store.storedUnitDelta = -1;
        ReviewServiceTest.assertCode(() -> publication.publish(draft, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        store.storedUnitDelta = 0;

        MemberRun first = ReviewFakes.run("hipaa-45-cfr", "part-164", 'b');
        UUID firstDraft = approved(first);
        // a second draft of the same normalization run, approved before the first publication
        UUID sameRun = approved(first);
        publication.publish(firstDraft, publisher);
        ReviewServiceTest.assertCode(() -> publication.publish(sameRun, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.catalogs).hasSize(1);
    }

    @Test
    @Tag("NORM-16")
    @Tag("FR-07")
    void NORM16_FR07_aParserFixWithTheSameContentHashPublishes() {
        UUID firstDraft = approved(ReviewFakes.run("hipaa-45-cfr", "part-164", 'b', ReviewFakes.NOW.minusSeconds(60)));
        UUID parserFix = approved(ReviewFakes.run("hipaa-45-cfr", "part-164", 'b', ReviewFakes.NOW));
        publication.publish(firstDraft, publisher);
        assertThat(publication.publish(parserFix, publisher).state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(store.catalogs).hasSize(2);
    }

    @Test
    @Tag("NORM-16")
    @Tag("INV-01")
    void NORM16_INV01_publishRefusesAStaleDraft() {
        UUID older = approved(ReviewFakes.run("hipaa-45-cfr", "part-164", 'b', ReviewFakes.NOW.minusSeconds(60)));
        UUID newer = approved(ReviewFakes.run("hipaa-45-cfr", "part-164", 'c', ReviewFakes.NOW));
        publication.publish(newer, publisher);
        ReviewServiceTest.assertCode(() -> publication.publish(older, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.catalogs).hasSize(1);
        assertThat(store.pointerVersion).isEqualTo(1);
    }

    @Test
    @Tag("NORM-17")
    @Tag("NORM-18")
    void NORM17_NORM18_publishCreatesCatalogAndEmptyRulesetVersionsAndAnAuditEvent() {
        MemberRun run = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a');
        UUID draft = approved(run);

        ReviewResult result = publication.publish(draft, publisher);

        assertThat(result.state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(result.version()).isEqualTo(3);
        assertThat(result.catalogVersionId().value()).isEqualTo("catalog_2026_11_26_1");
        assertThat(result.rulesetVersionId().value()).isEqualTo("ruleset_2026_11_26_1");
        assertThat(store.catalogs).singleElement().satisfies(c -> {
            assertThat(c.memberRunIds()).containsExactly(run.runId());
            assertThat(c.previous()).isNull();
            assertThat(c.publishedBy()).isEqualTo("publisher-1");
        });
        assertThat(store.rulesets).singleElement().satisfies(r -> assertThat(r.ruleCount()).isZero());
        assertThat(store.audits).singleElement().satisfies(a -> {
            assertThat(a.action()).isEqualTo("catalog.publish");
            assertThat(a.targetType()).isEqualTo("catalog_version");
            assertThat(a.targetRef()).isEqualTo("catalog_2026_11_26_1");
            assertThat(a.targetVersion()).isEqualTo("ruleset_2026_11_26_1");
            assertThat(a.actorRef()).isEqualTo("publisher-1");
            assertThat(a.scope()).isEqualTo(Scope.sharedCatalog());
            assertThat(a.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
        });
        assertThat(store.decisions).last().satisfies(d -> {
            assertThat(d.action()).isEqualTo(ReviewAction.PUBLISH);
            assertThat(d.role()).isEqualTo(ReviewRole.CATALOG_PUBLISHER);
        });
    }

    @Test
    @Tag("NORM-19")
    @Tag("ING-19")
    void NORM19_ING19_publishAdvancesThePointerAndSupersedesThePrevious() {
        MemberRun nistOld = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a');
        MemberRun hipaa = ReviewFakes.run("hipaa-45-cfr", "part-164", 'b');
        MemberRun nistNew = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'c');

        publication.publish(approved(nistOld), publisher);
        publication.publish(approved(hipaa), publisher);
        ReviewResult third = publication.publish(approved(nistNew), publisher);

        assertThat(store.pointer).isEqualTo(third.catalogVersionId());
        assertThat(store.rulesetPointer).isEqualTo(third.rulesetVersionId());
        assertThat(store.pointerVersion).isEqualTo(3);
        assertThat(store.catalogs.get(2).previous()).isEqualTo(store.catalogs.get(1).id());
        assertThat(store.catalogs.get(2).memberRunIds()).containsExactly(hipaa.runId(), nistNew.runId());
        assertThat(store.statuses).containsExactly(
                "catalog_2026_11_26_1:PUBLISHED",
                "catalog_2026_11_26_1:SUPERSEDED", "catalog_2026_11_26_2:PUBLISHED",
                "catalog_2026_11_26_2:SUPERSEDED", "catalog_2026_11_26_3:PUBLISHED");

        UUID racing = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'd'));
        store.loseNextPointerCas = true;
        ReviewServiceTest.assertCode(() -> publication.publish(racing, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
    }

    @Test
    @Tag("AC-05")
    @Tag("NORM-16")
    void AC05_NORM16_publishRefusesUndecidedProposals() {
        MemberRun run = ReviewFakes.run("hipaa-45-cfr", "part-164", 'b');
        UUID draft = approved(run);
        UUID proposal = UUID.randomUUID();
        store.proposals(draft, new ProposalCheck(proposal, ProposalStatus.AI_PROPOSED, true, true, true));
        ReviewServiceTest.assertCode(() -> publication.publish(draft, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.catalogs).isEmpty();

        store.proposals(draft, new ProposalCheck(proposal, ProposalStatus.ACCEPTED, true, true, true));
        AcceptedRule rule = new AcceptedRule(proposal, "ecfr:45/164.104",
                "{\"schemaVersion\":\"predicate/1\",\"root\":{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}}",
                ContentHash.parse("sha256:" + "d".repeat(64)), List.of("ecfr:45/164.104"));
        store.accepted.put(draft, List.of(rule));
        ReviewResult result = publication.publish(draft, publisher);
        assertThat(result.state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(store.rules.get(result.rulesetVersionId())).containsExactly(new PlannedRule(proposal, rule.unitLocator(),
                run.runId(), rule.predicateJson(), rule.predicateHash(), rule.supportingLocators(), RuleOrigin.ACCEPTED,
                null));
        assertThat(result.carryForward()).isEqualTo(new CarryCounts(1, 0, 0, 0, 0));
        assertThat(store.rulesets).singleElement().satisfies(r -> assertThat(r.ruleCount()).isEqualTo(1));
    }

    @Test
    @Tag("AC-05")
    @Tag("NORM-16")
    void AC05_NORM16_publishRefusesAVerifierFailedProposalUntilItIsRejected() {
        UUID draft = approved(ReviewFakes.run("hipaa-45-cfr", "part-164", 'b'));
        UUID proposal = UUID.randomUUID();
        store.proposals(draft, new ProposalCheck(proposal, ProposalStatus.VERIFIER_FAILED, true, true, true));
        ReviewServiceTest.assertCode(() -> publication.publish(draft, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.catalogs).isEmpty();
        assertThat(store.rulesets).isEmpty();

        store.proposals(draft, new ProposalCheck(proposal, ProposalStatus.REJECTED, true, true, true));
        ReviewResult result = publication.publish(draft, publisher);
        assertThat(result.state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(store.rulesets).singleElement().satisfies(r -> assertThat(r.ruleCount()).isZero());
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aPlanFindingRefusesPublicationAndWritesNothing() {
        MemberRun run = ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a');
        UUID draft = approved(run);
        UUID otherRun = UUID.randomUUID();
        // a/1 changed under a published rule and no carry decision exists: CARRY_DECISION_MISSING
        store.carry = new CarryForwardInputs(run.runId(),
                List.of(new CatalogUnit("a/1", otherRun, ContentHash.of(new byte[] {1}))),
                List.of(new CatalogUnit("a/1", run.runId(), ContentHash.of(new byte[] {2}))),
                List.of(new BaseRule(UUID.randomUUID(), otherRun, UUID.randomUUID(), "a/1", "{}",
                        ContentHash.of(new byte[] {3}), List.of("a/1"))), List.of(), List.of());
        ReviewServiceTest.assertCode(() -> publication.publish(draft, publisher), ReviewErrorCode.PUBLICATION_CONFLICT);
        assertThat(store.catalogs).isEmpty();
        assertThat(store.rulesets).isEmpty();
        assertThat(store.rules).isEmpty();
        assertThat(store.pointerVersion).isZero();
        assertThat(store.state(draft)).isEqualTo(DraftState.HUMAN_APPROVED);
    }

    @Test
    @Tag("RKG-14")
    void RKG14_publicationDropsAStaleCopyMemberAndAuditsIt() {
        MemberRun copy = ReviewFakes.run("hipaa-45-cfr", "demo", 'c');
        publication.publish(approved(copy), publisher);
        MemberRun crawler = ReviewFakes.run("hipaa-45-cfr", "part-164", 'd');
        store.carry = new CarryForwardInputs(crawler.runId(), List.of(),
                List.of(new CatalogUnit("a/1", copy.runId(), ContentHash.of(new byte[] {1}), true),
                        new CatalogUnit("a/1", crawler.runId(), ContentHash.of(new byte[] {2}))),
                List.of(), List.of(), List.of());
        UUID draft = approved(crawler);

        ReviewResult result = publication.publish(draft, publisher);

        assertThat(result.state()).isEqualTo(DraftState.PUBLISHED);
        assertThat(store.catalogs.get(0).memberRunIds()).as("history keeps the copy").containsExactly(copy.runId());
        assertThat(store.catalogs.get(1).memberRunIds()).containsExactly(crawler.runId());
        assertThat(store.audits).filteredOn(a -> a.action().equals("catalog.copy_dropped")).singleElement()
                .satisfies(a -> {
                    assertThat(a.targetType()).isEqualTo("run");
                    assertThat(a.targetRef()).isEqualTo(copy.runId().toString());
                    assertThat(a.targetVersion()).isEqualTo(store.catalogs.get(1).id().value());
                    assertThat(a.outcome()).isEqualTo(AuditOutcome.SUCCEEDED);
                    assertThat(a.scope()).isEqualTo(Scope.sharedCatalog());
                });
    }

    @Test
    @Tag("RKG-16")
    void RKG16_aDiffWriteFailureFailsThePublication() {
        UUID draft = approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a'));
        store.failDiffInsert = true;

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> publication.publish(draft, publisher))
                .isInstanceOf(IllegalStateException.class);

        assertThat(store.pointer).isNull();
        assertThat(store.pointerVersion).isZero();
        assertThat(store.diffs).isEmpty();
    }

    @Test
    @Tag("RKG-16")
    void RKG16_eachPublicationStoresItsDiffHeaderChainedToThePreviousVersion() {
        publication.publish(approved(ReviewFakes.run("nist-sp-800-53-r5", "catalog", 'a')), publisher);
        publication.publish(approved(ReviewFakes.run("hipaa-45-cfr", "part-164", 'b')), publisher);

        assertThat(store.diffs).hasSize(2);
        assertThat(store.diffs.get(0).from()).isNull();
        assertThat(store.diffs.get(1).from()).isEqualTo(store.catalogs.get(0).id());
        assertThat(store.diffs.get(1).to()).isEqualTo(store.catalogs.get(1).id());
    }
}
