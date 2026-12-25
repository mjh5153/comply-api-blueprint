package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.application.CarryForwardView;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.BaseRule;
import io.github.mjh5153.comply.review.domain.CarryChoice;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.CarryReason;
import io.github.mjh5153.comply.review.domain.CarryUnit;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"RKG-03", "RKG-06", "RKG-08"})
class JdbcCarryDecisionRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("RKG-06")
    void RKG06_aDecisionAndItsAuditAreWrittenTogetherAndAreAppendOnly() {
        ScenarioWorld w = new ScenarioWorld(DB);
        UUID decisionId = w.changedUnitWithKeepDecision();
        JdbcClient admin = DB.admin();

        Map<String, Object> audit = admin.sql("""
                        select actor_ref, target_type, target_ref, outcome from comply.catalog_audit_event
                        where action = 'catalog.carry_decision' and target_version = :d""")
                .param("d", decisionId.toString()).query().singleRow();
        String draftId = admin.sql("select draft_id::text from comply.rule_carry_decision where decision_id = :d")
                .param("d", decisionId).query(String.class).single();
        assertThat(audit).containsEntry("actor_ref", "eval-reviewer")
                .containsEntry("target_type", "rule_carry_decision")
                .containsEntry("target_ref", draftId)
                .containsEntry("outcome", "SUCCEEDED");
        assertThatThrownBy(() -> admin.sql("delete from comply.rule_carry_decision where decision_id = :d")
                .param("d", decisionId).update()).rootCause().hasMessageContaining("append-only");
        assertThatThrownBy(() -> admin.sql("update comply.rule_carry_decision set decision = 'RETIRE' "
                + "where decision_id = :d").param("d", decisionId).update()).rootCause().hasMessageContaining("append-only");
    }

    @Test
    @Tag("RKG-08")
    void RKG08_recordRefusesADraftThatMovedOrLeftTheDecidableStates() {
        ScenarioWorld w = new ScenarioWorld(DB);
        ScenarioWorld.Pending p = w.pendingDecision();
        JdbcCarryDecisionRepository repo = new JdbcCarryDecisionRepository(DB.loginAs("api_rw").dataSource());

        CarryDecision stale = p.decision(CarryChoice.KEEP);
        assertThat(repo.record(stale, p.audit(stale), p.version() + 1)).isFalse();
        CarryDecision fresh = p.decision(CarryChoice.KEEP);
        assertThat(repo.record(fresh, p.audit(fresh), p.version())).isTrue();
        assertThat(DB.admin().sql("select count(*) from comply.rule_carry_decision where draft_id = :d")
                .param("d", p.draftId()).query(Integer.class).single()).isEqualTo(1);

        DB.admin().sql("update comply.catalog_draft set state = 'VALIDATED', version = version + 1 where draft_id = :d")
                .param("d", p.draftId()).update();
        CarryDecision late = p.decision(CarryChoice.RETIRE);
        assertThat(repo.record(late, p.audit(late), p.version() + 1)).isFalse();
        assertThat(DB.admin().sql("select count(*) from comply.catalog_audit_event where target_ref = :d")
                .param("d", p.draftId().toString()).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @Tag("RKG-06")
    void RKG06_theApiRoleCanAuditOnlyAStoredCarryDecision() {
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());

        assertThatThrownBy(() -> api.sql("select comply.audit_carry_decision(gen_random_uuid(), gen_random_uuid(), null)")
                .query().singleRow()).rootCause().hasMessageContaining("no carry decision to audit");
    }

    @Test
    @Tag("RKG-08")
    void RKG08_aCarryDecisionIsAuditedOnceASecondAuditCallIsRefused() {
        ScenarioWorld w = new ScenarioWorld(DB);
        UUID decisionId = w.changedUnitWithKeepDecision();
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());

        assertThatThrownBy(() -> api.sql("select comply.audit_carry_decision(gen_random_uuid(), :d, null)")
                .param("d", decisionId).query().singleRow())
                .rootCause().isInstanceOf(SQLException.class)
                .hasMessageContaining("catalog_audit_event_one_per_carry_decision")
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("23505"));
        assertThat(DB.admin().sql("""
                        select count(*) from comply.catalog_audit_event
                        where action = 'catalog.carry_decision' and target_version = :d""")
                .param("d", decisionId.toString()).query(Integer.class).single()).isEqualTo(1);
    }

    /**
     * Spec §11 k: another source's publication copies the base rule into a new ruleset under a new rule_id. A decision
     * made before it is keyed on the base rule's proposal and base hash, so it still applies, and a draft that was
     * already approved publishes without a new decision.
     */
    @Test
    @Tag("RKG-03")
    void RKG03_aDecisionSurvivesAnotherSourcesPublicationAndTheApprovedDraftStillPublishes() {
        ScenarioWorld w = new ScenarioWorld(DB);
        UUID decisionId = w.changedUnitWithKeepDecision();
        assertThat(w.validate("a2").outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);
        assertThat(w.approve("a2").state()).isEqualTo(DraftState.HUMAN_APPROVED);
        UUID decidedOn = DB.admin().sql("select base_rule_id from comply.rule_carry_decision where decision_id = :d")
                .param("d", decisionId).query(UUID.class).single();

        w.run("b1", "part-b", ScenarioWorld.control("nist:ac-2", "Account management"));
        w.propose("b1", "nist:ac-2", ScenarioWorld.baseline("LOW"), "nist:ac-2");
        w.accept("b1", "nist:ac-2");
        w.released("b1");
        BaseRule recarried = w.carryInputs("a2").baseRules().stream()
                .filter(r -> r.unitLocator().equals(w.loc("nist:ac-1"))).findFirst().orElseThrow();
        assertThat(recarried.ruleId()).as("source B's publication re-carried a1's rule under a new rule_id")
                .isNotEqualTo(decidedOn);

        ReviewResult a2 = w.publish("a2");

        assertThat(a2.outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);
        assertThat(w.ruleOrigins(a2.rulesetVersionId().value()))
                .containsExactly("nist:ac-1=CARRIED_BY_DECISION", "nist:ac-2=CARRIED_IDENTICAL");
        assertThat(DB.admin().sql("""
                        select carried_from from comply.catalog_rule
                        where ruleset_version_id = :r and unit_locator = :l""")
                .param("r", a2.rulesetVersionId().value()).param("l", w.loc("nist:ac-1")).query(UUID.class).single())
                .isEqualTo(recarried.ruleId());
    }

    @Test
    @Tag("RKG-08")
    void RKG08_theViewShowsTheBaseCatalogAndBothBodiesOfAPendingUnit() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.changedUnit();

        CarryForwardView v = w.carryView("a2");

        assertThat(v.baseCatalogVersionId()).startsWith("catalog_");
        assertThat(v.pending()).singleElement().satisfies(i -> {
            assertThat(i.unit().unitLocator()).isEqualTo(w.loc("nist:ac-1"));
            assertThat(i.oldBodyJson()).contains("\"Access policy\"");
            assertThat(i.newBodyJson()).contains("\"Access policy, revised\"");
        });
        assertThat(v.decided()).isEmpty();
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aKeptChangedRuleIsPublishedAsCarriedByDecision() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.changedUnitWithKeepDecision();

        ReviewResult a2 = w.released("a2");

        assertThat(w.ruleOrigins(a2.rulesetVersionId().value())).containsExactly("nist:ac-1=CARRIED_BY_DECISION");
        // Other worlds' rules in the shared database are carried identically; only this world's outcome is fixed.
        assertThat(a2.carryForward()).extracting(CarryCounts::accepted, CarryCounts::carriedByDecision,
                CarryCounts::retired).containsExactly(0, 1, 0);
    }

    @Test
    @Tag("RKG-03")
    void RKG03_aNewerRetireSupersedesAnOlderKeep() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.changedUnitWithKeepDecision();
        w.decide("a2", "nist:ac-1", CarryChoice.RETIRE, CarryReason.RULE_NO_LONGER_SUPPORTED);

        ReviewResult a2 = w.released("a2");

        assertThat(w.ruleOrigins(a2.rulesetVersionId().value())).isEmpty();
        assertThat(a2.carryForward()).extracting(CarryCounts::accepted, CarryCounts::carriedByDecision,
                CarryCounts::retired).containsExactly(0, 0, 1);
    }

    @Test
    @Tag("RKG-03")
    void RKG03_atTheSameDecidedAtTheGreaterDecisionIdWinsInJavaAndInTheInsertGuard() {
        ScenarioWorld w = new ScenarioWorld(DB);
        ScenarioWorld.Pending p = w.pendingDecision();
        CarryUnit u = p.unit();
        OffsetDateTime at = OffsetDateTime.now(ZoneOffset.UTC);
        String tail = UUID.randomUUID().toString().substring(24);
        insertDecision(p.draftId(), u, UUID.fromString("ffffffff-0000-4000-8000-" + tail), "KEEP", at);
        insertDecision(p.draftId(), u, UUID.fromString("00000000-0000-4000-8000-" + tail), "RETIRE", at);

        ReviewResult a2 = w.released("a2");

        assertThat(w.ruleOrigins(a2.rulesetVersionId().value())).containsExactly("nist:ac-1=CARRIED_BY_DECISION");
    }

    private static void insertDecision(UUID draftId, CarryUnit u, UUID id, String decision, OffsetDateTime at) {
        DB.admin().sql("""
                        insert into comply.rule_carry_decision (decision_id, draft_id, unit_locator, base_rule_id,
                            base_proposal_id, base_hash, decision, reason, subject_ref, role, decided_at)
                        values (:id, :draft, :locator, :base, :proposal, :hash, :decision, 'OTHER', 'eval-reviewer',
                            'CATALOG_REVIEWER', :at)""")
                .param("id", id).param("draft", draftId).param("locator", u.unitLocator())
                .param("base", u.baseRule().ruleId()).param("proposal", u.baseRule().proposalId())
                .param("hash", u.baseHash().value())
                .param("decision", decision).param("at", at).update();
    }
}
