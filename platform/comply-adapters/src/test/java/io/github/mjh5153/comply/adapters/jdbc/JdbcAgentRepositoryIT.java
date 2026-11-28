package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.tuple;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.inference.domain.AgentRunRecord;
import io.github.mjh5153.comply.inference.domain.AgentRunState;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.DraftContext;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.InferenceRecord;
import io.github.mjh5153.comply.inference.domain.PolicyDecision;
import io.github.mjh5153.comply.inference.domain.ProposalStatusCode;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.inference.domain.ToolInvocation;
import io.github.mjh5153.comply.inference.domain.ToolName;
import io.github.mjh5153.comply.inference.domain.VerifierCode;
import io.github.mjh5153.comply.inference.domain.VerifierFinding;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.review.domain.ReviewException;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactType;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"AGT-21", "OBS-26", "ARCH-13", "NORM-12", "NORM-14", "AGT-14"})
class JdbcAgentRepositoryIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final RecordedInstant AT = new RecordedInstant(Instant.parse("2026-11-26T12:00:00Z"));
    final DataSource api = DB.loginAs("api_rw").dataSource();
    final JdbcAgentRecordRepository records = new JdbcAgentRecordRepository(api);
    final JdbcProposalRepository proposals = new JdbcProposalRepository(api);
    final JdbcEvidenceReader evidence = new JdbcEvidenceReader(api);

    static AgentRunRecord run(UUID draftId) {
        return new AgentRunRecord(UUID.randomUUID(), draftId, AgentRunRecord.AGENT_TYPE, AgentRunRecord.AGENT_VERSION,
                AgentRunRecord.TOOL_POLICY, AT);
    }

    static ContentHash hash(String s) {
        return ContentHash.of(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @Tag("AGT-21")
    @Tag("OBS-26")
    void AGT21_OBS26_runInferenceAndToolRecordsAreStored() {
        UUID draft = SEEDS.nistDraft().draftId();
        AgentRunRecord run = run(draft);
        assertThat(records.start(run)).isTrue();
        records.advance(run.agentRunId(), AgentRunState.IMPACT_DONE, 0);
        records.inference(new InferenceRecord(UUID.randomUUID(), run.agentRunId(), AgentStage.CHANGE_IMPACT, null,
                "model-x", "change-impact.v1", hash("in"), hash("out"), "change-impact/1",
                InferenceRecord.Validation.VALID, null, 100, 50, 12, 155, AT));
        records.inference(new InferenceRecord(UUID.randomUUID(), run.agentRunId(), AgentStage.RULE_PROPOSAL,
                "nist:ac-1", "model-x", "rule-proposal.v1", hash("in2"), null, "rule-proposal/1",
                InferenceRecord.Validation.NOT_RUN, FailReason.MODEL_TIMEOUT, 0, 0, 30000, 0, AT));
        records.tool(new ToolInvocation(UUID.randomUUID(), run.agentRunId(), ToolName.READ_NORMALIZED_RECORD,
                hash("READ_NORMALIZED_RECORD\nnist:ac-1"), PolicyDecision.ALLOWED, 1, AT));
        records.finish(run.agentRunId(), AgentRunState.FAILED_CLOSED, FailReason.MODEL_TIMEOUT, 1, true, AT);

        JdbcClient admin = DB.admin();
        assertThat(admin.sql("select state, reason, iterations, budget_outcome, ended_at is not null as ended, "
                        + "scope_type from comply.agent_run where agent_run_id = :id")
                .param("id", run.agentRunId())
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getString(4),
                        rs.getBoolean(5), rs.getString(6))).single())
                .containsExactly("FAILED_CLOSED", "MODEL_TIMEOUT", 1, "WITHIN", true, "SHARED_CATALOG");
        assertThat(admin.sql("select stage, status, failure, output_hash from comply.inference_run "
                        + "where agent_run_id = :id order by stage")
                .param("id", run.agentRunId())
                .query((rs, n) -> Arrays.asList(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .list())
                .containsExactly(Arrays.asList("CHANGE_IMPACT", "SUCCEEDED", null, hash("out").value()),
                        Arrays.asList("RULE_PROPOSAL", "FAILED", "MODEL_TIMEOUT", null));
        assertThat(admin.sql("select tool, decision, result_count from comply.agent_tool_invocation "
                        + "where agent_run_id = :id").param("id", run.agentRunId())
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getInt(3))).single())
                .containsExactly("READ_NORMALIZED_RECORD", "ALLOWED", 1);
    }

    @Test
    @Tag("ARCH-13")
    void ARCH13_aSecondActiveRunOnTheSameDraftIsRefused() {
        UUID draft = SEEDS.nistDraft().draftId();
        AgentRunRecord first = run(draft);
        assertThat(records.start(first)).isTrue();
        assertThat(records.start(run(draft))).isFalse();

        records.finish(first.agentRunId(), AgentRunState.FAILED_CLOSED, FailReason.ABANDONED, 0, true, AT);
        assertThat(records.start(run(draft))).as("a finished run frees the draft").isTrue();
        assertThat(DB.admin().sql("select count(*) from comply.agent_run where draft_id = :d").param("d", draft)
                .query(Integer.class).single()).isEqualTo(2);
    }

    /** The runbook's "Stale active run" update, run as api_rw: the only role allowed to end a run. */
    static final String FAIL_STALE_RUN = """
            update comply.agent_run
               set state = 'FAILED_CLOSED', reason = 'ABANDONED', budget_outcome = 'WITHIN', ended_at = now()
             where agent_run_id = :run and draft_id = :draft
               and state not in ('STAGED', 'FAILED_CLOSED')
               and started_at < now() - interval '15 minutes'""";

    @Test
    @Tag("ARCH-13")
    @Tag("AGT-21")
    void ARCH13_AGT21_theRunbookStaleRunUpdateFreesTheDraftAndNeverTouchesAFinishedRun() {
        UUID draft = SEEDS.nistDraft().draftId();
        AgentRunRecord stranded = run(draft);
        assertThat(records.start(stranded)).isTrue();
        records.advance(stranded.agentRunId(), AgentRunState.VERIFIED, 1);
        assertThat(records.start(run(draft))).as("the stranded run blocks the draft").isFalse();

        JdbcClient asApi = JdbcClient.create(api);
        assertThat(asApi.sql("select agent_run_id from comply.agent_run where draft_id = :d "
                        + "and state not in ('STAGED', 'FAILED_CLOSED')").param("d", draft)
                .query(UUID.class).single()).isEqualTo(stranded.agentRunId());
        assertThat(asApi.sql(FAIL_STALE_RUN).param("run", stranded.agentRunId()).param("draft", draft).update())
                .isEqualTo(1);
        assertThat(DB.admin().sql("select state, reason, budget_outcome, ended_at is not null from comply.agent_run "
                        + "where agent_run_id = :id").param("id", stranded.agentRunId())
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4)))
                .single()).containsExactly("FAILED_CLOSED", "ABANDONED", "WITHIN", true);
        // run again, it matches nothing: a finished run is never rewritten
        assertThat(asApi.sql(FAIL_STALE_RUN).param("run", stranded.agentRunId()).param("draft", draft).update())
                .isZero();
        assertThat(records.start(run(draft))).as("the draft is free again").isTrue();
    }

    @Test
    @Tag("NORM-12")
    @Tag("NORM-14")
    void NORM12_NORM14_stageAllMovesTheDraftAndInsertsProposalsAtomically() {
        UUID draft = SEEDS.nistDraft().draftId();
        DraftContext context = evidence.load(draft).orElseThrow();
        assertThat(context.state()).isEqualTo(DraftState.DRAFT_PARSED);
        assertThat(context.parserId()).isEqualTo("oscal-catalog-json");
        assertThat(context.units()).extracting(EvidenceUnit::locator, EvidenceUnit::kind)
                .containsExactly(tuple("nist:ac-1", "CONTROL"), tuple("nist:catalog", "PART"));
        assertThat(context.unit("nist:ac-1").orElseThrow().bodyJson()).contains("Policy and Procedures");
        assertThat(context.publishedBodies()).as("nothing is published for this source yet").isEmpty();
        assertThat(evidence.load(UUID.randomUUID())).isEmpty();

        AgentRunRecord run = run(draft);
        records.start(run);
        UUID inference = UUID.randomUUID();
        records.inference(new InferenceRecord(inference, run.agentRunId(), AgentStage.RULE_PROPOSAL, "nist:ac-1",
                "model-x", "rule-proposal.v1", hash("in"), hash("out"), "rule-proposal/1",
                InferenceRecord.Validation.VALID, null, 100, 50, 12, 155, AT));
        String body = "{\"schemaVersion\":\"rule-proposal/1\"}";
        StagedProposal ok = new StagedProposal(UUID.randomUUID(), "nist:ac-1", ProposalStatusCode.AI_PROPOSED, body,
                hash(body), List.of(), List.of(inference));
        StagedProposal failed = new StagedProposal(UUID.randomUUID(), "nist:catalog",
                ProposalStatusCode.VERIFIER_FAILED, body, hash(body),
                List.of(new VerifierFinding(VerifierCode.NOT_ENTAILED, "nist:catalog")), List.of(inference));

        assertThat(proposals.stageAll(draft, context.version() + 7, run.agentRunId(), List.of(ok, failed), AT))
                .as("a stale version writes nothing").isFalse();
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_PARSED");
        assertThat(SEEDS.count("rule_proposal where draft_id = '" + draft + "'")).isZero();

        assertThat(proposals.stageAll(draft, context.version(), run.agentRunId(), List.of(ok, failed), AT)).isTrue();
        assertThat(SEEDS.state(draft)).isEqualTo("DRAFT_AI_PROPOSED");
        assertThat(DB.admin().sql("select unit_locator, status, version, findings::text, cardinality(inference_ids) "
                        + "from comply.rule_proposal where draft_id = :d order by unit_locator")
                .param("d", draft)
                .query((rs, n) -> List.of(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getString(4),
                        rs.getInt(5))).list())
                .containsExactly(
                        List.of("nist:ac-1", "AI_PROPOSED", 0L, "[]", 1),
                        List.of("nist:catalog", "VERIFIER_FAILED", 0L,
                                "[{\"code\": \"NOT_ENTAILED\", \"locator\": \"nist:catalog\"}]", 1));
        assertThat(proposals.stageAll(draft, context.version(), run.agentRunId(), List.of(ok), AT))
                .as("the draft has moved; a second staging is refused").isFalse();

        // Atomicity proper: the compare-and-set succeeds, then the second insert violates
        // UNIQUE (draft_id, agent_run_id, unit_locator). The whole transaction must roll back.
        UUID other = SEEDS.nistDraft().draftId();
        DraftContext otherContext = evidence.load(other).orElseThrow();
        AgentRunRecord otherRun = run(other);
        assertThat(records.start(otherRun)).isTrue();
        UUID otherInference = UUID.randomUUID();
        records.inference(new InferenceRecord(otherInference, otherRun.agentRunId(), AgentStage.RULE_PROPOSAL,
                "nist:ac-1", "model-x", "rule-proposal.v1", hash("in"), hash("out"), "rule-proposal/1",
                InferenceRecord.Validation.VALID, null, 100, 50, 12, 155, AT));
        StagedProposal first = new StagedProposal(UUID.randomUUID(), "nist:ac-1", ProposalStatusCode.AI_PROPOSED, body,
                hash(body), List.of(), List.of(otherInference));
        StagedProposal duplicate = new StagedProposal(UUID.randomUUID(), "nist:ac-1", ProposalStatusCode.AI_PROPOSED,
                body, hash(body), List.of(), List.of(otherInference));

        ReviewException refused = catchThrowableOfType(ReviewException.class,
                () -> proposals.stageAll(other, otherContext.version(), otherRun.agentRunId(),
                        List.of(first, duplicate), AT));

        assertThat(refused).as("the duplicate locator is refused after the compare-and-set").isNotNull();
        assertThat(refused.code()).isEqualTo(ReviewErrorCode.CONCURRENT_UPDATE);
        assertThat(SEEDS.state(other)).as("the compare-and-set rolled back").isEqualTo("DRAFT_PARSED");
        assertThat(evidence.load(other).orElseThrow().version()).isEqualTo(otherContext.version());
        assertThat(SEEDS.count("rule_proposal where draft_id = '" + other + "'"))
                .as("the first insert rolled back too").isZero();
    }

    @Test
    @Tag("AGT-14")
    void AGT14_theFactCatalogLoadsTheLatestVersionOfEachSeededFact() {
        Map<String, FactDefinition> facts = new JdbcFactCatalog(api).facts();
        assertThat(facts).containsOnlyKeys("hipaa.covered_entity", "hipaa.business_associate", "hipaa.entity_type",
                "hipaa.workforce_size", "nist.control_baseline", "nist.system_in_scope");
        assertThat(facts.get("nist.control_baseline"))
                .isEqualTo(new FactDefinition("nist.control_baseline", FactType.ENUM, List.of("LOW", "MODERATE", "HIGH"),
                        1, true));
        assertThat(facts.get("hipaa.covered_entity").type()).isEqualTo(FactType.BOOLEAN);
    }
}
