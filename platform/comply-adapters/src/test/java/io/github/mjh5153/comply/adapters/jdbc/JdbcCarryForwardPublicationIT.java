package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.evals.ScenarioWorld;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.review.application.ReviewResult;
import io.github.mjh5153.comply.review.domain.CarryCounts;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"RKG-01", "RKG-02", "RKG-09"})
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
}
