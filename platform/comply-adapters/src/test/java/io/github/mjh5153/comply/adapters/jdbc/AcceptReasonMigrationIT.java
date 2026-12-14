package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * V14 (RGW-API-11): the reason now follows the action. A scratch database is taken to V13, given a reasonless accept as
 * V13 allowed, then taken to V14. Foreign keys and triggers are switched off for the inserts (session_replication_role
 * replica) so a bare review_decision row needs no draft or proposal; CHECK constraints still apply under replica.
 */
@Implements({"RGW-API-11"})
class AcceptReasonMigrationIT {
    @Test
    @Tag("RGW-API-11")
    void RGWAPI11_v14TiesTheReasonToTheActionAndKeepsReasonlessAcceptsFromBefore() {
        Login migrator = MigrationRollbackIT.scratchDatabase("rgw6_accept_reason");
        MigrationRollbackIT.migrate(migrator, 13);
        // One connection, so the session_replication_role set here holds for every insert below.
        JdbcClient jdbc = JdbcClient.create(new SingleConnectionDataSource(migrator.url(),
                MigrationRollbackIT.DB.superuser().username(), MigrationRollbackIT.DB.superuser().password(), true));
        jdbc.sql("set session_replication_role = replica").update();
        UUID legacy = insert(jdbc, "ACCEPT_PROPOSAL", null);

        MigrationRollbackIT.migrate(migrator, 14);

        assertThat(jdbc.sql("select action || ':' || coalesce(reason, 'none') from comply.review_decision "
                + "where decision_id = :id").param("id", legacy).query(String.class).single())
                .as("an accept recorded before V14 still loads, with no reason").isEqualTo("ACCEPT_PROPOSAL:none");
        assertThat(jdbc.sql("select convalidated from pg_constraint where conname = 'review_decision_reason_by_action'")
                .query(Boolean.class).single()).as("added NOT VALID, never validated").isFalse();

        insert(jdbc, "ACCEPT_PROPOSAL", "ENTAILED_AS_CITED");
        insert(jdbc, "REJECT_PROPOSAL", "NOT_ENTAILED");
        insert(jdbc, "REJECT", "OTHER");
        insert(jdbc, "APPROVE", null);
        refused(jdbc, "ACCEPT_PROPOSAL", null, "an accept without a reason");
        refused(jdbc, "ACCEPT_PROPOSAL", "NOT_ENTAILED", "a reject code on an accept");
        refused(jdbc, "REJECT_PROPOSAL", "ENTAILED_AS_CITED", "an accept code on a reject");
        refused(jdbc, "REJECT", "MINOR_WORDING_ONLY", "an accept code on a draft reject");
        refused(jdbc, "APPROVE", "ENTAILED_AS_CITED", "a reason on another action");
        refused(jdbc, "ACCEPT_PROPOSAL", "BECAUSE", "an unknown code");
    }

    private static void refused(JdbcClient jdbc, String action, String reason, String what) {
        assertThatThrownBy(() -> insert(jdbc, action, reason)).as(what)
                .hasMessageContaining("review_decision_reason_by_action");
    }

    private static UUID insert(JdbcClient jdbc, String action, String reason) {
        UUID id = UUID.randomUUID();
        boolean onProposal = action.endsWith("_PROPOSAL");
        jdbc.sql("""
                insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                    decided_at, reason, findings, artifact_type, proposal_id)
                values (:id, :d, :a, 'SUCCEEDED', 'reviewer-it', 'CATALOG_REVIEWER', now(), :r, '{}', :t, :p)""")
                .param("id", id).param("d", UUID.randomUUID()).param("a", action).param("r", reason)
                .param("t", onProposal ? "RULE_PROPOSAL" : "DRAFT")
                .param("p", onProposal ? UUID.randomUUID() : null).update();
        return id;
    }
}
