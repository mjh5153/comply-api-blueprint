package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Implements({"DATA-16", "DATA-17", "DATA-32", "ARCH-18", "AC-05", "AGT-21", "INV-17", "NORM-13", "AGT-32"})
class AgentTablesIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final Set<String> FORBIDDEN_COLUMN_WORDS =
            Set.of("prompt", "response", "reasoning", "completion", "message", "text", "tenant", "subject");
    /** A version identifier of a prompt template, not prompt content (DATA-16 records versions). */
    static final Set<String> VERSION_COLUMNS = Set.of("inference_run.prompt_version");

    static JdbcClient admin() {
        return DB.admin();
    }

    static JdbcClient as(String role) {
        return JdbcClient.create(DB.loginAs(role).dataSource());
    }

    static int status(UUID proposalId, String status) {
        return as("api_rw").sql("UPDATE comply.rule_proposal SET status = :s, version = version + 1 "
                + "WHERE proposal_id = :id").param("s", status).param("id", proposalId).update();
    }

    @Test
    @Tag("DATA-16")
    @Tag("DATA-32")
    void DATA16_DATA32_agentRecordsHaveNoColumnForPromptsResponsesOrReasoning() {
        List<String> columns = admin().sql("SELECT table_name || '.' || column_name FROM information_schema.columns "
                + "WHERE table_schema = 'comply' AND table_name IN ('agent_run', 'inference_run', 'agent_tool_invocation')")
                .query(String.class).list();
        assertThat(columns).hasSizeGreaterThan(30);
        assertThat(columns).contains(VERSION_COLUMNS.toArray(new String[0]));
        assertThat(columns).filteredOn(c -> !VERSION_COLUMNS.contains(c))
                .noneMatch(c -> FORBIDDEN_COLUMN_WORDS.stream().anyMatch(c::contains));
    }

    @Test
    @Tag("DATA-17")
    void DATA17_proposalDecisionsAreReviewDecisionsNotACopy() {
        List<String> tables = admin().sql("SELECT table_name FROM information_schema.tables WHERE table_schema = 'comply' "
                + "AND (table_name LIKE '%decision%' OR table_name LIKE '%review%')").query(String.class).list();
        assertThat(tables).containsExactlyInAnyOrder("review_decision", "rule_carry_decision");
        assertThat(admin().sql("SELECT column_name FROM information_schema.columns WHERE table_schema = 'comply' "
                + "AND table_name = 'rule_proposal'").query(String.class).list())
                .doesNotContain("decided_by", "decided_at", "reason", "subject_ref");
    }

    @Test
    @Tag("ARCH-18")
    void ARCH18_proposalStatusMovesOnlyAlongItsStateMachine() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        UUID failed = AgentSeeds.stagedProposal(DB, "VERIFIER_FAILED").proposalId();
        assertThatThrownBy(() -> status(failed, "ACCEPTED")).rootCause()
                .hasMessageContaining("rule_proposal transition not allowed");
        assertThatThrownBy(() -> as("api_rw").sql("UPDATE comply.rule_proposal SET body = '{}'::jsonb "
                + "WHERE proposal_id = :id").param("id", staged.proposalId()).update()).rootCause()
                .hasMessageContaining("permission denied");
        AgentSeeds.acceptProposal(DB, staged);
        assertThat(admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", staged.proposalId()).query(String.class).single()).isEqualTo("ACCEPTED");
        assertThatThrownBy(() -> status(staged.proposalId(), "REJECTED")).rootCause()
                .hasMessageContaining("rule_proposal transition not allowed");
        assertThatThrownBy(() -> as("api_rw").sql("DELETE FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", staged.proposalId()).update()).isInstanceOf(DataAccessException.class);
    }

    @Test
    @Tag("ARCH-18")
    @Tag("AC-05")
    void ARCH18_AC05_aProposalCannotBeStagedAlreadyDecided() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        for (String status : List.of("ACCEPTED", "REJECTED")) {
            assertThatThrownBy(() -> as("api_rw").sql("""
                    INSERT INTO comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                        body, body_hash, findings, inference_ids, staged_at)
                    SELECT gen_random_uuid(), draft_id, agent_run_id, 'nist:ac-9', :s, 0, body, body_hash, findings,
                        inference_ids, now() FROM comply.rule_proposal WHERE proposal_id = :p""")
                    .param("s", status).param("p", staged.proposalId()).update())
                    .rootCause().hasMessageContaining("rule_proposal must be staged undecided");
        }
        assertThatThrownBy(() -> as("api_rw").sql("""
                INSERT INTO comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                SELECT gen_random_uuid(), draft_id, agent_run_id, 'nist:ac-9', 'AI_PROPOSED', 3, body, body_hash,
                    findings, inference_ids, now() FROM comply.rule_proposal WHERE proposal_id = :p""")
                .param("p", staged.proposalId()).update())
                .rootCause().hasMessageContaining("rule_proposal must be staged undecided");
    }

    @Test
    @Tag("ARCH-18")
    @Tag("AC-05")
    void ARCH18_AC05_aProposalCannotBeDecidedWithoutAMatchingReviewDecision() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        assertThatThrownBy(() -> status(staged.proposalId(), "ACCEPTED")).rootCause()
                .hasMessageContaining("rule_proposal decision has no matching review_decision");
        assertThat(admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", staged.proposalId()).query(String.class).single()).isEqualTo("AI_PROPOSED");
        // a decision of the wrong action does not satisfy the guard
        assertThatThrownBy(() -> decideAs("api_rw", staged, "ACCEPTED", "REJECT_PROPOSAL", "NOT_ENTAILED")).rootCause()
                .hasMessageContaining("rule_proposal decision has no matching review_decision");
    }

    @Test
    @Tag("ARCH-18")
    @Tag("AC-05")
    void ARCH18_AC05_aProposalIsDecidedWhenItsMatchingReviewDecisionIsInTheSameTransaction() {
        AgentSeeds.Staged accepted = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        decideAs("api_rw", accepted, "ACCEPTED", "ACCEPT_PROPOSAL", "ENTAILED_AS_CITED");
        AgentSeeds.Staged rejected = AgentSeeds.stagedProposal(DB, "VERIFIER_FAILED");
        decideAs("api_rw", rejected, "REJECTED", "REJECT_PROPOSAL", "NOT_ENTAILED");
        assertThat(admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", accepted.proposalId()).query(String.class).single()).isEqualTo("ACCEPTED");
        assertThat(admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", rejected.proposalId()).query(String.class).single()).isEqualTo("REJECTED");
    }

    @Test
    @Tag("ARCH-18")
    @Tag("AC-05")
    void ARCH18_AC05_theDecisionMayBeRecordedBeforeTheStatusUpdateInTheSameTransaction() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        DataSource dataSource = DB.loginAs("api_rw").dataSource();
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(tx -> {
            JdbcClient jdbc = JdbcClient.create(dataSource);
            insertDecision(jdbc, staged, "ACCEPT_PROPOSAL", "ENTAILED_AS_CITED");
            jdbc.sql("UPDATE comply.rule_proposal SET status = 'ACCEPTED', version = version + 1 WHERE proposal_id = :p")
                    .param("p", staged.proposalId()).update();
        });
        assertThat(admin().sql("SELECT status FROM comply.rule_proposal WHERE proposal_id = :id")
                .param("id", staged.proposalId()).query(String.class).single()).isEqualTo("ACCEPTED");
    }

    /** Status update, then decision, in one transaction as the given role. */
    static void decideAs(String role, AgentSeeds.Staged staged, String status, String action, String reason) {
        DataSource dataSource = DB.loginAs(role).dataSource();
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(tx -> {
            JdbcClient jdbc = JdbcClient.create(dataSource);
            jdbc.sql("UPDATE comply.rule_proposal SET status = :s, version = version + 1 WHERE proposal_id = :p")
                    .param("s", status).param("p", staged.proposalId()).update();
            insertDecision(jdbc, staged, action, reason);
        });
    }

    static void insertDecision(JdbcClient jdbc, AgentSeeds.Staged staged, String action, String reason) {
        jdbc.sql("""
                INSERT INTO comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role, decided_at,
                    reason, findings, artifact_type, proposal_id)
                VALUES (:id, :d, :a, 'SUCCEEDED', 'reviewer-it', 'CATALOG_REVIEWER', now(), :r, '{}', 'RULE_PROPOSAL', :p)""")
                .param("id", UUID.randomUUID()).param("d", staged.draftId()).param("a", action).param("r", reason)
                .param("p", staged.proposalId()).update();
    }

    @Test
    @Tag("AGT-21")
    void AGT21_agentRecordsAreAppendOnlyAndAFinishedRunCannotChange() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");   // its run is STAGED
        assertThatThrownBy(() -> as("api_rw").sql("UPDATE comply.agent_run SET iterations = 2 WHERE agent_run_id = :id")
                .param("id", staged.runId()).update()).rootCause().hasMessageContaining("agent_run is finished");
        for (String table : List.of("inference_run", "agent_tool_invocation")) {
            assertThatThrownBy(() -> admin().sql("DELETE FROM comply." + table).update())
                    .isInstanceOf(DataAccessException.class);
        }
    }

    @Test
    @Tag("INV-17")
    @Tag("NORM-13")
    @Tag("AGT-32")
    void INV17_NORM13_AGT32_theApiRoleCannotWriteRulesPublishedTablesOrThePointer() {
        for (String sql : List.of(
                "INSERT INTO comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator, predicate, "
                        + "predicate_hash, supporting_locators, created_at) VALUES (gen_random_uuid(), 'x', "
                        + "gen_random_uuid(), 'x', '{}', 'sha256:" + "0".repeat(64) + "', ARRAY['x'], now())",
                "UPDATE comply.current_published SET version = version + 1",
                "INSERT INTO comply.catalog_version_status (catalog_version_id, status, recorded_at) VALUES ('x', 'PUBLISHED', now())",
                "INSERT INTO comply.fact_definition (fact_id, version, fact_type, status) VALUES ('a.b', 9, 'BOOLEAN', 'CONFIRMED')")) {
            assertThatThrownBy(() -> as("api_rw").sql(sql).update()).rootCause().hasMessageContaining("permission denied");
        }
    }
}
