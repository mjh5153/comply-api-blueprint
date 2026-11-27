package io.github.mjh5153.comply.adapters.jdbc.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Seeds a finished agent run and one staged proposal for the agent table ITs. */
@Implements({"AGT-21"})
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
        UUID draft = new ReviewSeeds(db).nistDraft().draftId();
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
                .param("body", "{\"schemaVersion\":\"rule-proposal/1\"}").param("bodyHash", hash())
                .param("inference", inference.toString()).update();
        return new Staged(draft, run, proposal);
    }

    private static String hash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
