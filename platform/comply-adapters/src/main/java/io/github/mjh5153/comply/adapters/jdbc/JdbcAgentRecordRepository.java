package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.AgentRecordRepository;
import io.github.mjh5153.comply.inference.domain.AgentRunRecord;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.InferenceRecord;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Durable run, inference and tool records (AGT-21, OBS-26). The one-active-run index refuses a second run (ARCH-13). */
@Implements({"AGT-21", "OBS-26", "ARCH-13"})
public final class JdbcAgentRecordRepository implements AgentRecordRepository {
    private static final String SCOPE = "SHARED_CATALOG";
    private final JdbcClient jdbc;

    public JdbcAgentRecordRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public boolean start(AgentRunRecord run) {
        try {
            jdbc.sql("""
                            insert into comply.agent_run (agent_run_id, draft_id, scope_type, agent_type, agent_version,
                                tool_policy_version, state, started_at)
                            values (:id, :draft, :scope, :type, :version, :policy, 'STARTED', :at)""")
                    .param("id", run.agentRunId()).param("draft", run.draftId()).param("scope", SCOPE)
                    .param("type", run.agentType()).param("version", run.agentVersion())
                    .param("policy", run.toolPolicyVersion()).param("at", utc(run.startedAt()))
                    .update();
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }

    @Override
    public void advance(UUID agentRunId, AgentRunState state, int iterations) {
        guarded(() -> jdbc.sql("update comply.agent_run set state = :s, iterations = :i where agent_run_id = :id")
                .param("s", state.name()).param("i", iterations).param("id", agentRunId).update());
    }

    @Override
    public void finish(UUID agentRunId, AgentRunState state, FailReason reason, int iterations, boolean withinBudget,
            RecordedInstant endedAt) {
        guarded(() -> jdbc.sql("""
                        update comply.agent_run set state = :s, reason = :r, iterations = :i, budget_outcome = :b,
                            ended_at = :at
                        where agent_run_id = :id""")
                .param("s", state.name()).param("r", reason == null ? null : reason.name()).param("i", iterations)
                .param("b", withinBudget ? "WITHIN" : "EXCEEDED").param("at", utc(endedAt)).param("id", agentRunId)
                .update());
    }

    @Override
    public void inference(InferenceRecord r) {
        guarded(() -> jdbc.sql("""
                        insert into comply.inference_run (inference_id, agent_run_id, scope_type, stage, unit_locator,
                            model_id, prompt_version, input_hash, output_hash, schema_name, validation, status, failure,
                            input_tokens, output_tokens, latency_ms, cost_micros, recorded_at)
                        values (:id, :run, :scope, :stage, :locator, :model, :prompt, :in, :out, :schema, :validation,
                            :status, :failure, :inTokens, :outTokens, :latency, :cost, :at)""")
                .param("id", r.inferenceId()).param("run", r.agentRunId()).param("scope", SCOPE)
                .param("stage", r.stage().name()).param("locator", r.unitLocator()).param("model", r.modelId())
                .param("prompt", r.promptVersion()).param("in", r.inputHash().value())
                .param("out", r.outputHash() == null ? null : r.outputHash().value())
                .param("schema", r.schemaName()).param("validation", r.validation().name())
                .param("status", r.succeeded() ? "SUCCEEDED" : "FAILED")
                .param("failure", r.failure() == null ? null : r.failure().name())
                .param("inTokens", r.inputTokens()).param("outTokens", r.outputTokens())
                .param("latency", Math.toIntExact(r.latencyMs())).param("cost", r.costMicros())
                .param("at", utc(r.recordedAt()))
                .update());
    }

    @Override
    public void tool(ToolInvocation t) {
        guarded(() -> jdbc.sql("""
                        insert into comply.agent_tool_invocation (invocation_id, agent_run_id, tool, argument_hash,
                            decision, result_count, recorded_at)
                        values (:id, :run, :tool, :hash, :decision, :count, :at)""")
                .param("id", t.invocationId()).param("run", t.agentRunId()).param("tool", t.tool().name())
                .param("hash", t.argumentHash().value()).param("decision", t.decision().name())
                .param("count", t.resultCount()).param("at", utc(t.recordedAt()))
                .update());
    }

    private static OffsetDateTime utc(RecordedInstant at) {
        return at.value().atOffset(ZoneOffset.UTC);
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }
}
