package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.application.port.CarryDecisionRepository;
import io.github.mjh5153.comply.review.domain.CarryDecision;
import io.github.mjh5153.comply.review.domain.ReviewErrorCode;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.Scope;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Carry decisions on the API pool (V15 grants): decision and audit in one transaction, guarded by the draft row. The API
 * role cannot write catalog_audit_event (SEC-07); V15's comply.audit_carry_decision writes the decision's event from
 * the stored row, so the event's actor, target and time are the decision's own.
 */
@Implements({"RKG-06", "RKG-08"})
public final class JdbcCarryDecisionRepository implements CarryDecisionRepository {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final TransactionTemplate readOnly;

    public JdbcCarryDecisionRepository(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        JdbcTransactionManager manager = new JdbcTransactionManager(dataSource);
        this.transactions = new TransactionTemplate(manager);
        this.readOnly = new TransactionTemplate(manager);
        this.readOnly.setReadOnly(true);
    }

    @Override
    public boolean record(CarryDecision d, AuditEvent event, long expectedDraftVersion) {
        requireEventOf(d, event);
        return guarded(() -> Boolean.TRUE.equals(transactions.execute(status -> {
            Optional<Boolean> ok = jdbc.sql("""
                            select version = :v and state in ('DRAFT_PARSED', 'DRAFT_AI_PROPOSED')
                            from comply.catalog_draft where draft_id = :d for share""")
                    .param("v", expectedDraftVersion).param("d", d.draftId()).query(Boolean.class).optional();
            if (!ok.orElse(false)) {
                return false;
            }
            jdbc.sql("""
                            insert into comply.rule_carry_decision (decision_id, draft_id, unit_locator, base_rule_id,
                                base_proposal_id, base_hash, decision, reason, subject_ref, role, decided_at)
                            values (:id, :draft, :locator, :base, :proposal, :hash, :decision, :reason, :subject,
                                'CATALOG_REVIEWER', :at)""")
                    .param("id", d.decisionId()).param("draft", d.draftId()).param("locator", d.unitLocator())
                    .param("base", d.baseRuleId()).param("proposal", d.baseProposalId())
                    .param("hash", d.baseHash().value())
                    .param("decision", d.choice().name()).param("reason", d.reason().name())
                    .param("subject", d.subjectRef()).param("at", d.decidedAt().value().atOffset(ZoneOffset.UTC))
                    .update();
            jdbc.sql("select comply.audit_carry_decision(:audit, :decision, :trace)")
                    .param("audit", event.auditId()).param("decision", d.decisionId()).param("trace", event.traceRef())
                    .query((RowCallbackHandler) rs -> { });
            return true;
        })));
    }

    @Override
    public Map<String, String> unitBodies(UUID runId, Collection<String> locators) {
        return guarded(() -> readOnly.execute(status -> {
            Map<String, String> bodies = new LinkedHashMap<>();
            jdbc.sql("select locator, body::text as body from comply.normalized_unit "
                            + "where run_id = :r and locator = any(:l)")
                    .param("r", runId).param("l", locators.toArray(String[]::new))
                    .query((RowCallbackHandler) rs -> bodies.put(rs.getString("locator"), rs.getString("body")));
            return bodies;
        }));
    }

    @Override
    public Optional<String> currentCatalogVersionId() {
        return guarded(() -> readOnly.execute(status ->
                Optional.ofNullable(ReviewDataAccess.currentPointer(jdbc, false).catalogVersionId())
                        .map(CatalogVersionId::value)));
    }

    /** The stored event is derived from the decision row; an event describing anything else is a caller bug. */
    private static void requireEventOf(CarryDecision d, AuditEvent event) {
        if (event.scope() != Scope.sharedCatalog() || !"catalog.carry_decision".equals(event.action())
                || !"rule_carry_decision".equals(event.targetType()) || !d.draftId().toString().equals(event.targetRef())
                || !d.decisionId().toString().equals(event.targetVersion())) {
            throw new IllegalArgumentException("the audit event does not describe this carry decision");
        }
    }

    private static <T> T guarded(Supplier<T> work) {
        try {
            return work.get();
        } catch (RuntimeException e) {
            throw ReviewDataAccess.translate(e, ReviewErrorCode.CONCURRENT_UPDATE);
        }
    }
}
