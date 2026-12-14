package io.github.mjh5153.comply.adapters.jdbc.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Seeds a finished agent run and one staged proposal for the agent table ITs. */
@Implements({"AGT-21", "RGW-API-06"})
public final class AgentSeeds {
    public record Staged(UUID draftId, UUID runId, UUID proposalId) {
    }

    private AgentSeeds() {
    }

    /**
     * A NIST draft moved to DRAFT_AI_PROPOSED with a STAGED run, one inference, one tool invocation and one proposal in
     * the given status.
     */
    public static Staged stagedProposal(PostgresTestDatabase db, String status) {
        return stagedProposal(db, status, "{\"schemaVersion\":\"rule-proposal/1\"}");
    }

    /** As above, with the given proposal body (a full rule-proposal/1 document when the test reads its predicate). */
    public static Staged stagedProposal(PostgresTestDatabase db, String status, String bodyJson) {
        return stagedProposalOn(db, new ReviewSeeds(db).nistDraft().draftId(), status, bodyJson);
    }

    /** A staged run and one proposal at nist:ac-1 on an existing DRAFT_PARSED or DRAFT_AI_PROPOSED draft. */
    public static Staged stagedProposalOn(PostgresTestDatabase db, UUID draft, String status, String bodyJson) {
        UUID run = UUID.randomUUID();
        UUID inference = UUID.randomUUID();
        UUID proposal = UUID.randomUUID();
        db.admin().sql("update comply.catalog_draft set state = 'DRAFT_AI_PROPOSED', version = version + 1 "
                + "where draft_id = :d and state = 'DRAFT_PARSED'").param("d", draft).update();
        db.admin().sql("""
                insert into comply.agent_run (agent_run_id, draft_id, scope_type, agent_type, agent_version,
                    tool_policy_version, state, iterations, budget_outcome, started_at, ended_at)
                values (:run, :draft, 'SHARED_CATALOG', 'RULE_PROPOSAL_WORKFLOW', 1, 'tool-policy/1', 'STAGED', 0,
                    'WITHIN', now(), now())""")
                .param("run", run).param("draft", draft).update();
        db.admin().sql("""
                insert into comply.inference_run (inference_id, agent_run_id, scope_type, stage, unit_locator, model_id,
                    prompt_version, input_hash, output_hash, schema_name, validation, status, input_tokens,
                    output_tokens, latency_ms, cost_micros, recorded_at)
                values (:inference, :run, 'SHARED_CATALOG', 'RULE_PROPOSAL', 'nist:ac-1', 'scripted-model',
                    'rule-proposal.v1', :input, :output, 'rule-proposal/1', 'VALID', 'SUCCEEDED', 10, 10, 5, 1, now())""")
                .param("inference", inference).param("run", run).param("input", hash()).param("output", hash()).update();
        db.admin().sql("""
                insert into comply.agent_tool_invocation (invocation_id, agent_run_id, tool, argument_hash, decision,
                    result_count, recorded_at)
                values (:invocation, :run, 'READ_NORMALIZED_RECORD', :arguments, 'ALLOWED', 1, now())""")
                .param("invocation", UUID.randomUUID()).param("run", run).param("arguments", hash()).update();
        db.admin().sql("""
                insert into comply.rule_proposal(proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                values (:proposal, :draft, :run, 'nist:ac-1', :status, 0, cast(:body as jsonb), :bodyHash,
                    '[]'::jsonb, array[cast(:inference as uuid)], now())""")
                .param("proposal", proposal).param("draft", draft).param("run", run).param("status", status)
                .param("body", bodyJson).param("bodyHash", hash())
                .param("inference", inference.toString()).update();
        return new Staged(draft, run, proposal);
    }

    /**
     * Another proposal in the same run and draft, at another locator, with the same body and inference. Insert rules
     * allow only AI_PROPOSED or VERIFIER_FAILED at version 0.
     */
    public static Staged extraProposal(PostgresTestDatabase db, Staged staged, String locator, String status,
            String findingsJson) {
        UUID proposal = UUID.randomUUID();
        db.admin().sql("""
                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                select :proposal, p.draft_id, p.agent_run_id, :locator, :status, 0, p.body, :bodyHash,
                    cast(:findings as jsonb), p.inference_ids, now()
                from comply.rule_proposal p where p.proposal_id = :p""")
                .param("proposal", proposal).param("locator", locator).param("status", status)
                .param("bodyHash", hash()).param("findings", findingsJson).param("p", staged.proposalId()).update();
        return new Staged(staged.draftId(), staged.runId(), proposal);
    }

    /** count AI_PROPOSED proposals at nist:bulk-00001.. in the staged proposal's draft and run (query-plan tests). */
    public static void bulkProposals(PostgresTestDatabase db, Staged staged, int count) {
        db.admin().sql("""
                insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status, version,
                    body, body_hash, findings, inference_ids, staged_at)
                select gen_random_uuid(), p.draft_id, p.agent_run_id, 'nist:bulk-' || lpad(g::text, 5, '0'),
                    'AI_PROPOSED', 0, p.body,
                    'sha256:' || encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'),
                    '[]'::jsonb, p.inference_ids, now()
                from comply.rule_proposal p cross join generate_series(1, :count) g
                where p.proposal_id = :p""")
                .param("count", count).param("p", staged.proposalId()).update();
    }

    /** Accepts an AI_PROPOSED proposal: the guarded status update and the ACCEPT_PROPOSAL decision in one transaction. */
    public static void acceptProposal(PostgresTestDatabase db, Staged staged) {
        decide(db, staged, "ACCEPTED", "ACCEPT_PROPOSAL", "ENTAILED_AS_CITED");
    }

    /** Rejects a proposal: the guarded status update and the REJECT_PROPOSAL decision in one transaction. */
    public static void rejectProposal(PostgresTestDatabase db, Staged staged) {
        decide(db, staged, "REJECTED", "REJECT_PROPOSAL", "NOT_ENTAILED");
    }

    private static void decide(PostgresTestDatabase db, Staged staged, String status, String action, String reason) {
        DataSource dataSource = db.superuser().dataSource();
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(tx -> {
            JdbcClient jdbc = JdbcClient.create(dataSource);
            jdbc.sql("update comply.rule_proposal set status = :s, version = version + 1 where proposal_id = :p")
                    .param("s", status).param("p", staged.proposalId()).update();
            jdbc.sql("""
                    insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                        decided_at, reason, findings, artifact_type, proposal_id)
                    values (:id, :d, :a, 'SUCCEEDED', 'reviewer-it', 'CATALOG_REVIEWER', now(), :r, '{}',
                        'RULE_PROPOSAL', :p)""")
                    .param("id", UUID.randomUUID()).param("d", staged.draftId()).param("a", action)
                    .param("r", reason).param("p", staged.proposalId()).update();
        });
    }

    private static String hash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
