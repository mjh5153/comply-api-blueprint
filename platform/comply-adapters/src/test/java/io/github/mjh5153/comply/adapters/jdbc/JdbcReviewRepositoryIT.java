package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.adapters.normalize.schema.NetworkntCanonicalValidator;
import io.github.mjh5153.comply.inference.domain.Confidence;
import io.github.mjh5153.comply.inference.domain.ConfidenceLevel;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CarryForwardPlan;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import io.github.mjh5153.comply.review.domain.DraftSnapshot;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ProposalCheck;
import io.github.mjh5153.comply.review.domain.ProposalStatus;
import io.github.mjh5153.comply.review.domain.ReviewAction;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import io.github.mjh5153.comply.review.domain.UnitCheck;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"DATA-18", "DATA-11", "FR-07", "NORM-16", "DATA-34", "RKG-03"})
class JdbcReviewRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    final DataSource api = DB.loginAs("api_rw").dataSource();
    final JdbcReviewRepository repository = new JdbcReviewRepository(api, new NetworkntCanonicalValidator());

    static ReviewDecision decision(UUID draft, ReviewAction action, ReviewOutcome outcome, List<FindingCode> findings) {
        return new ReviewDecision(UUID.randomUUID(), draft, action, outcome, "reviewer-it", action.requiredRole(),
                new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z")), null, findings, null);
    }

    @Test
    @Tag("FR-07")
    @Tag("NORM-16")
    void FR07_NORM16_aSnapshotCarriesTheRunAndAPerUnitSchemaResult() {
        ReviewSeeds.Seeded good = SEEDS.nistDraft();
        ReviewSeeds.Seeded bad = SEEDS.nistDraftWithInvalidUnit();

        DraftSnapshot snapshot = repository.snapshot(good.draftId()).orElseThrow();
        assertThat(snapshot.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(snapshot.run().runId()).isEqualTo(good.runId());
        assertThat(snapshot.runSucceeded()).isTrue();
        assertThat(snapshot.recordedUnitCount()).isEqualTo(2);
        assertThat(snapshot.units()).extracting(UnitCheck::locator, UnitCheck::schemaValid)
                .containsExactly(tuple("nist:ac-1", true), tuple("nist:catalog", true));
        assertThat(repository.snapshot(bad.draftId()).orElseThrow().units()).extracting(UnitCheck::schemaValid)
                .containsExactly(false, true);
        assertThat(repository.snapshot(UUID.randomUUID())).isEmpty();
    }

    @Test
    @Tag("DATA-34")
    void DATA34_theSnapshotCarriesAPrecomputedCheckPerProposal() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        DraftSnapshot snapshot = repository.snapshot(staged.draftId()).orElseThrow();
        assertThat(snapshot.proposals()).singleElement().satisfies(p -> {
            assertThat(p.proposalId()).isEqualTo(staged.proposalId());
            assertThat(p.status()).isEqualTo(ProposalStatus.AI_PROPOSED);
            // the seeded body is not a full rule-proposal/1 document, so its predicate is invalid
            assertThat(p.predicateValid()).isFalse();
        });
    }

    static final Set<String> RUN_LOCATORS = Set.of("nist:ac-1", "nist:catalog");
    static final String IN_SCOPE = "nist.system_in_scope";

    /** The check of one rule-proposal/1 document against the real fact catalog and the locators of the run. */
    static ProposalCheck checkOf(Predicate predicate, List<String> requiredFacts, List<String> supporting,
            String unitLocator) {
        String body = new JacksonStageCodec().encodeProposal(new RuleProposal(unitLocator, predicate, requiredFacts,
                List.of(), new Confidence(ConfidenceLevel.HIGH, ConfidenceLevel.MEDIUM), supporting,
                RuleProposal.OPERATION));
        Map<String, FactDefinition> facts = JdbcFactCatalog.load(DB.admin());
        return JdbcReviewRepository.check(UUID.randomUUID(), ProposalStatus.ACCEPTED, unitLocator, body, facts,
                RUN_LOCATORS);
    }

    /** predicateValid, factsDefined, locatorsPresent, in that order. */
    static List<Boolean> flags(ProposalCheck c) {
        return List.of(c.predicateValid(), c.factsDefined(), c.locatorsPresent());
    }

    @Test
    @Tag("DATA-34")
    void DATA34_aValidProposalOverDefinedFactsAndRunLocatorsPassesAllThreeChecks() {
        ProposalCheck c = checkOf(new Predicate.FactEquals(IN_SCOPE, true), List.of(IN_SCOPE),
                List.of("nist:ac-1", "nist:catalog"), "nist:ac-1");
        assertThat(flags(c)).containsExactly(true, true, true);
        assertThat(c.status()).isEqualTo(ProposalStatus.ACCEPTED);
    }

    @Test
    @Tag("DATA-34")
    void DATA34_eachDefectClearsExactlyItsOwnFlag() {
        // an undefined fact clears factsDefined only
        assertThat(flags(checkOf(new Predicate.FactEquals("nist.no_such_fact", true), List.of("nist.no_such_fact"),
                List.of("nist:ac-1"), "nist:ac-1"))).containsExactly(true, false, true);
        // a supporting locator outside the run clears locatorsPresent only
        assertThat(flags(checkOf(new Predicate.FactEquals(IN_SCOPE, true), List.of(IN_SCOPE),
                List.of("nist:ac-1", "nist:zz-9"), "nist:ac-1"))).containsExactly(true, true, false);
        // a locator the predicate names that is outside the run clears locatorsPresent only
        assertThat(flags(checkOf(new Predicate.ScopeIncludes("nist:zz-9"), List.of(),
                List.of("nist:ac-1"), "nist:ac-1"))).containsExactly(true, true, false);
        // the proposal's own unit outside the run clears locatorsPresent only
        assertThat(flags(checkOf(new Predicate.FactEquals(IN_SCOPE, true), List.of(IN_SCOPE),
                List.of("nist:ac-1"), "nist:zz-9"))).containsExactly(true, true, false);
        // a value of the wrong type for the fact clears predicateValid only
        assertThat(flags(checkOf(new Predicate.FactEquals(IN_SCOPE, "yes"), List.of(IN_SCOPE),
                List.of("nist:ac-1"), "nist:ac-1"))).containsExactly(false, true, true);
    }

    @Test
    @Tag("DATA-34")
    void DATA34_aBodyThatDoesNotDecodeIsAnInvalidPredicateAndKeepsTheUnitLocatorCheck() {
        Map<String, FactDefinition> facts = JdbcFactCatalog.load(DB.admin());
        String undecodable = "{\"schemaVersion\":\"rule-proposal/1\"}";
        assertThat(flags(JdbcReviewRepository.check(UUID.randomUUID(), ProposalStatus.AI_PROPOSED, "nist:ac-1",
                undecodable, facts, RUN_LOCATORS))).containsExactly(false, true, true);
        assertThat(flags(JdbcReviewRepository.check(UUID.randomUUID(), ProposalStatus.AI_PROPOSED, "nist:zz-9",
                undecodable, facts, RUN_LOCATORS))).containsExactly(false, true, false);
    }

    @Test
    @Tag("DATA-18")
    @Tag("DATA-11")
    void DATA18_DATA11_decisionsAreStoredInsertOnly() {
        UUID draft = SEEDS.nistDraft().draftId();

        assertThat(repository.decide(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, List.of()), 1,
                DraftState.DRAFT_PARSED, DraftState.VALIDATED)).isFalse();
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_PARSED");
        assertThat(repository.decide(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.SUCCEEDED, List.of()), 0,
                DraftState.DRAFT_PARSED, DraftState.VALIDATED)).isTrue();
        repository.record(decision(draft, ReviewAction.VALIDATE, ReviewOutcome.FAILED, List.of(FindingCode.LOCATOR_MISSING)));
        assertThat(SEEDS.state(draft)).isEqualTo("VALIDATED");

        List<Map<String, Object>> rows = DB.admin().sql("""
                select action, outcome, subject_ref, role, array_to_string(findings, ',') as findings
                from comply.review_decision where draft_id = :d order by outcome desc""")
                .param("d", draft).query().listOfRows();
        assertThat(rows).extracting(r -> r.get("outcome") + ":" + r.get("findings"))
                .containsExactly("SUCCEEDED:", "FAILED:LOCATOR_MISSING");
        assertThat(rows).allSatisfy(r -> assertThat(r.get("role")).isEqualTo("CATALOG_REVIEWER"));

        JdbcClient asApi = JdbcClient.create(api);
        assertThatThrownBy(() -> asApi.sql("update comply.review_decision set outcome = 'FAILED' where draft_id = :d")
                .param("d", draft).update()).isInstanceOf(DataAccessException.class);
        for (String dml : List.of("update comply.review_decision set subject_ref = 'x' where draft_id = :d",
                "delete from comply.review_decision where draft_id = :d")) {
            assertThatThrownBy(() -> DB.admin().sql(dml).param("d", draft).update())
                    .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
        }
        assertThatThrownBy(() -> DB.admin().sql("truncate comply.review_decision").update())
                .isInstanceOf(DataAccessException.class).rootCause().hasMessageContaining("append-only");
    }

    @Test
    @Tag("RKG-03")
    void RKG03_carryForwardInputsSeeTheBaseRuleAndBothBodyHashes() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        w.released("a1");
        w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy, revised"));

        CarryForwardInputs in = w.carryInputs("a2");

        String stored = w.loc("nist:ac-1");
        assertThat(in.baseRules()).extracting(BaseRule::unitLocator).contains(stored);
        assertThat(CarryForwardPlan.of(in).pending()).extracting(CarryUnit::unitLocator).contains(stored);
    }
}
