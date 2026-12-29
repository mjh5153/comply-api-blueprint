package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import io.github.mjh5153.comply.review.domain.FindingCode;
import io.github.mjh5153.comply.review.domain.ReviewOutcome;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-01", "RKG-02", "RKG-09", "RKG-24"})
class JdbcCarryForwardPublicationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("RKG-01")
    void RKG01_publishingAnotherRequestKeepsTheFirstRequestsRules() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        ReviewResult a = w.released("a1");
        w.run("b1", "part-b", ScenarioWorld.control("nist:sc-1", "Comms policy"));
        w.propose("b1", "nist:sc-1", ScenarioWorld.baseline("HIGH"), "nist:sc-1");
        w.accept("b1", "nist:sc-1");
        ReviewResult b = w.released("b1");

        assertThat(w.ruleOrigins(b.rulesetVersionId().value()))
                .containsExactly("nist:ac-1=CARRIED_IDENTICAL", "nist:sc-1=ACCEPTED");
        // Other worlds' rules in the shared database are carried identically too; this world's are fixed.
        assertThat(b.carryForward()).extracting(CarryCounts::accepted, CarryCounts::carriedByDecision,
                CarryCounts::retired, CarryCounts::removedWithUnit).containsExactly(1, 0, 0, 0);
        assertThat(b.carryForward().carriedIdentical()).isGreaterThanOrEqualTo(1);
        assertThat(w.ruleOrigins(a.rulesetVersionId().value())).containsExactly("nist:ac-1=ACCEPTED");
    }

    @Test
    @Tag("RKG-02")
    void RKG02_theInsertGuardRefusesACarriedRowThatDiffersFromItsBase() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        ReviewResult a = w.released("a1");

        assertThatThrownBy(() -> w.insertTamperedCarriedRule(a.rulesetVersionId().value()))
                .hasMessageContaining("must copy an earlier rule exactly");
    }

    /**
     * Reaches the look-back path: a1's ruleset is not the current one (a legacy publication of another request drops
     * earlier rules), so b1 reads a1's rule from the older ruleset. A RETIRE decision on a1's own published draft,
     * inserted as the superuser, stands in for "retired while the run stayed in the catalog": the real flow replaces
     * a run when its request is re-published, so no service path leaves a retired rule readable by look-back.
     */
    @Test
    @Tag("RKG-24")
    void RKG24_aRuleRetiredWhileItsRunStayedIsNotResurrected() {
        ScenarioWorld w = new ScenarioWorld(DB);
        w.run("a1", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
        w.propose("a1", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
        w.accept("a1", "nist:ac-1");
        ReviewResult a = w.released("a1");
        w.run("c1", "part-c", ScenarioWorld.control("nist:sc-1", "Comms policy"));
        w.propose("c1", "nist:sc-1", ScenarioWorld.baseline("HIGH"), "nist:sc-1");
        w.accept("c1", "nist:sc-1");
        ReviewResult c = w.legacyRelease("c1");
        assertThat(c.outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);
        assertThat(w.ruleOrigins(c.rulesetVersionId().value())).containsExactly("nist:sc-1=ACCEPTED");

        w.run("b1", "part-b", ScenarioWorld.control("nist:si-1", "Integrity policy"));
        w.propose("b1", "nist:si-1", ScenarioWorld.baseline("HIGH"), "nist:si-1");
        w.accept("b1", "nist:si-1");
        // Before the decision the look-back carries a1's rule.
        assertThat(w.carryInputs("b1").baseRules()).extracting(r -> r.runId()).contains(w.runId("a1"));
        assertThat(w.carryInputs("b1").retiredProposals()).doesNotContain(w.proposalId("a1", "nist:ac-1"));

        try {
            UUID ruleId = DB.admin().sql("select rule_id from comply.catalog_rule where ruleset_version_id = :r"
                            + " and unit_locator = :l").param("r", a.rulesetVersionId().value())
                    .param("l", w.loc("nist:ac-1")).query(UUID.class).single();
            DB.admin().sql("""
                            insert into comply.rule_carry_decision (decision_id, draft_id, unit_locator, base_rule_id,
                                base_proposal_id, base_hash, decision, reason, subject_ref, role, decided_at)
                            values (:id, :draft, :locator, :rule, :proposal, :hash, 'RETIRE', 'RULE_NO_LONGER_SUPPORTED',
                                'it-reviewer', 'CATALOG_REVIEWER', :at)""")
                    .param("id", UUID.randomUUID()).param("draft", w.draftId("a1")).param("locator", w.loc("nist:ac-1"))
                    .param("rule", ruleId).param("proposal", w.proposalId("a1", "nist:ac-1"))
                    .param("hash", "sha256:" + "0".repeat(64)).param("at", OffsetDateTime.now()).update();

            assertThat(w.carryInputs("b1").retiredProposals()).containsExactly(w.proposalId("a1", "nist:ac-1"));
            ReviewResult b = w.release("b1");
            assertThat(b.outcome()).isEqualTo(ReviewOutcome.FAILED);
            assertThat(b.findings()).contains(FindingCode.RETIRED_RULE_RESURRECTION);
            assertThat(b.rulesetVersionId()).isNull();
        } finally {
            // The RETIRE row is append-only and the guard reads it for every later publication in the shared
            // database while a1's run is a catalog member, so replace the run: a2 re-publishes the request with an
            // accepted rule at the same unit.
            w.run("a2", "part-a", ScenarioWorld.control("nist:ac-1", "Access policy"));
            w.propose("a2", "nist:ac-1", ScenarioWorld.baseline("LOW"), "nist:ac-1");
            w.accept("a2", "nist:ac-1");
            assertThat(w.released("a2").outcome()).isEqualTo(ReviewOutcome.SUCCEEDED);
        }
    }
}
