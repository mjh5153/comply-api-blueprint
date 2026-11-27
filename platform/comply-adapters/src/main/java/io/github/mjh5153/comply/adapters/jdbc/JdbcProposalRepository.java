package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.ProposalRepository;
import io.github.mjh5153.comply.inference.domain.StagedProposal;
import io.github.mjh5153.comply.inference.domain.VerifierFinding;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Staging is one transaction: the draft compare-and-set, then every proposal (NORM-12, NORM-14, ARCH-18). */
@Implements({"NORM-12", "NORM-14", "ARCH-18", "AGT-13"})
public final class JdbcProposalRepository implements ProposalRepository {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    public JdbcProposalRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        this.transactions = new TransactionTemplate(new JdbcTransactionManager(dataSource));
    }

    @Override
    public boolean stageAll(UUID draftId, long expectedVersion, UUID agentRunId, List<StagedProposal> proposals,
            RecordedInstant stagedAt) {
        try {
            return Boolean.TRUE.equals(transactions.execute(status -> {
                if (!ReviewDataAccess.casDraft(jdbc, draftId, expectedVersion, DraftState.DRAFT_PARSED,
                        DraftState.DRAFT_AI_PROPOSED)) {
                    return false;
                }
                for (StagedProposal p : proposals) {
                    jdbc.sql("""
                                    insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator,
                                        status, version, body, body_hash, findings, inference_ids, staged_at)
                                    values (:id, :draft, :run, :locator, :status, 0, cast(:body as jsonb), :hash,
                                        cast(:findings as jsonb), cast(:inferences as uuid[]), :at)""")
                            .param("id", p.proposalId()).param("draft", draftId).param("run", agentRunId)
                            .param("locator", p.unitLocator()).param("status", p.status().name())
                            .param("body", p.bodyJson()).param("hash", p.bodyHash().value())
                            .param("findings", findings(p.findings()))
                            .param("inferences", p.inferenceIds().stream().map(UUID::toString).toArray(String[]::new))
                            .param("at", stagedAt.value().atOffset(ZoneOffset.UTC))
                            .update();
                }
                return true;
            }));
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }

    static String findings(List<VerifierFinding> findings) {
        List<Map<String, String>> rows = new ArrayList<>();
        for (VerifierFinding f : findings) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("code", f.code().name());
            row.put("locator", f.locator());
            rows.add(row);
        }
        try {
            return JSON.writeValueAsString(rows);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("findings are plain strings");
        }
    }
}
