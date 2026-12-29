package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.audit.domain.AuditEvent;
import io.github.mjh5153.comply.review.application.CurrentPointer;
import io.github.mjh5153.comply.review.application.LockedDraft;
import io.github.mjh5153.comply.review.application.RunRecord;
import io.github.mjh5153.comply.review.application.VersionToBackfill;
import io.github.mjh5153.comply.review.application.port.PublicationTx;
import io.github.mjh5153.comply.review.domain.AcceptedRule;
import io.github.mjh5153.comply.review.domain.CarryForwardInputs;
import io.github.mjh5153.comply.review.domain.CatalogVersion;
import io.github.mjh5153.comply.review.domain.CatalogVersionStatus;
import io.github.mjh5153.comply.review.domain.DiffHeader;
import io.github.mjh5153.comply.review.domain.DiffResult;
import io.github.mjh5153.comply.review.domain.DiffRule;
import io.github.mjh5153.comply.review.domain.DiffSide;
import io.github.mjh5153.comply.review.domain.DraftState;
import io.github.mjh5153.comply.review.domain.MemberRun;
import io.github.mjh5153.comply.review.domain.PlannedRule;
import io.github.mjh5153.comply.review.domain.ReviewDecision;
import io.github.mjh5153.comply.review.domain.RulesetVersion;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RecordedInstant;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** One publication's statements, all inside the caller's SERIALIZABLE transaction on the publisher pool. */
@Implements({"NORM-16", "NORM-17", "NORM-18", "NORM-19", "TF-12", "AGT-29", "AC-05", "RKG-01", "RKG-16"})
final class JdbcPublicationTx implements PublicationTx {
    private final JdbcClient jdbc;
    private final JdbcAuditLog auditLog;

    JdbcPublicationTx(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
        // Same DataSource, so the audit insert joins this transaction.
        this.auditLog = new JdbcAuditLog(dataSource);
    }

    @Override
    public Optional<LockedDraft> lockDraft(UUID draftId) {
        return jdbc.sql("select run_id, state, version from comply.catalog_draft where draft_id = :id for update")
                .param("id", draftId)
                .query((rs, n) -> new LockedDraft(draftId, rs.getObject("run_id", UUID.class),
                        DraftState.valueOf(rs.getString("state")), rs.getLong("version")))
                .optional();
    }

    @Override
    public int undecidedProposals(UUID draftId) {
        // Must match ProposalStatus.undecided(): AI_PROPOSED and VERIFIER_FAILED (plan decision 23).
        return jdbc.sql("""
                        select count(*) from comply.rule_proposal
                        where draft_id = :d and status in ('AI_PROPOSED', 'VERIFIER_FAILED')""")
                .param("d", draftId).query(Integer.class).single();
    }

    @Override
    public List<AcceptedRule> acceptedRules(UUID draftId) {
        return CarryForwardData.accepted(jdbc, draftId);
    }

    @Override
    public CarryForwardInputs carryForwardInputs(UUID draftId, MemberRun newRun, List<MemberRun> current) {
        return CarryForwardData.inputs(jdbc, draftId, newRun, current);
    }

    @Override
    public void insertRules(RulesetVersionId ruleset, List<PlannedRule> rules, RecordedInstant at) {
        for (PlannedRule r : rules) {
            jdbc.sql("""
                            insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator,
                                predicate, predicate_hash, supporting_locators, created_at, run_id, origin, carried_from)
                            values (:id, :ruleset, :proposal, :locator, cast(:predicate as jsonb), :hash, :locators, :at,
                                :run, :origin, :carriedFrom)""")
                    .param("id", UUID.randomUUID()).param("ruleset", ruleset.value())
                    .param("proposal", r.proposalId()).param("locator", r.unitLocator())
                    .param("predicate", r.predicateJson()).param("hash", r.predicateHash().value())
                    .param("locators", r.supportingLocators().toArray(String[]::new))
                    .param("at", at.value().atOffset(ZoneOffset.UTC))
                    .param("run", r.runId()).param("origin", r.origin().name()).param("carriedFrom", r.carriedFrom())
                    .update();
        }
    }

    @Override
    public Optional<String> approverOf(UUID draftId) {
        return jdbc.sql("""
                        select subject_ref from comply.review_decision
                        where draft_id = :id and action = 'APPROVE' and outcome = 'SUCCEEDED'
                        order by decided_at desc limit 1""")
                .param("id", draftId).query(String.class).optional();
    }

    @Override
    public RunRecord run(UUID runId) {
        return jdbc.sql("""
                        select run_id, source_id, request_key, content_hash, processed_at, status, unit_count
                        from comply.normalization_run where run_id = :id""")
                .param("id", runId)
                .query((rs, n) -> new RunRecord(ReviewDataAccess.memberRun(rs), rs.getString("status").equals("SUCCEEDED"),
                        rs.getInt("unit_count")))
                .single();
    }

    @Override
    public int storedUnitCount(UUID runId) {
        return jdbc.sql("select count(*) from comply.normalized_unit where run_id = :id").param("id", runId)
                .query(Integer.class).single();
    }

    @Override
    public CurrentPointer currentPointer() {
        return ReviewDataAccess.currentPointer(jdbc, true);
    }

    @Override
    public List<MemberRun> membersOf(CatalogVersionId catalogVersionId) {
        return ReviewDataAccess.membersOf(jdbc, catalogVersionId);
    }

    @Override
    public int nextCatalogSequence(LocalDate day) {
        String prefix = CatalogVersionId.on(day, 1).value();
        return jdbc.sql("select count(*) from comply.catalog_version where starts_with(catalog_version_id, :prefix)")
                .param("prefix", prefix.substring(0, prefix.length() - 1)).query(Integer.class).single() + 1;
    }

    @Override
    public void insertCatalogVersion(CatalogVersion v) {
        jdbc.sql("""
                        insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at)
                        values (:id, :draft, :previous, :by, :at)""")
                .param("id", v.id().value()).param("draft", v.draftId())
                .param("previous", v.previous() == null ? null : v.previous().value())
                .param("by", v.publishedBy()).param("at", v.publishedAt().value().atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public void insertMembers(CatalogVersion v) {
        for (UUID run : v.memberRunIds()) {
            jdbc.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:id, :run)")
                    .param("id", v.id().value()).param("run", run).update();
        }
    }

    @Override
    public void insertRulesetVersion(RulesetVersion r) {
        jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) values (:id, :c, :n)")
                .param("id", r.id().value()).param("c", r.catalogVersionId().value()).param("n", r.ruleCount()).update();
    }

    @Override
    public void audit(AuditEvent event) {
        auditLog.append(event);
    }

    @Override
    public void appendStatus(CatalogVersionId id, CatalogVersionStatus status, RecordedInstant at) {
        jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) values (:id, :s, :at)")
                .param("id", id.value()).param("s", status.name()).param("at", at.value().atOffset(ZoneOffset.UTC)).update();
    }

    @Override
    public boolean casPointer(long expectedVersion, CatalogVersionId catalog, RulesetVersionId ruleset) {
        return jdbc.sql("""
                        update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                            version = version + 1
                        where version = :expected""")
                .param("c", catalog.value()).param("r", ruleset.value()).param("expected", expectedVersion).update() == 1;
    }

    @Override
    public boolean casDraft(UUID draftId, long expectedVersion, DraftState from, DraftState to) {
        return ReviewDataAccess.casDraft(jdbc, draftId, expectedVersion, from, to);
    }

    @Override
    public void insertDecision(ReviewDecision decision) {
        ReviewDataAccess.insertDecision(jdbc, decision);
    }

    @Override
    public DiffSide diffSide(List<UUID> runIds) {
        return DiffData.side(jdbc, runIds);
    }

    @Override
    public List<DiffRule> diffRules(RulesetVersionId ruleset) {
        return DiffData.rules(jdbc, ruleset);
    }

    @Override
    public void insertDiff(DiffHeader header, DiffResult result) {
        DiffData.insert(jdbc, header, result);
    }

    @Override
    public List<VersionToBackfill> versionsWithoutDiff() {
        return jdbc.sql("""
                select v.catalog_version_id, v.previous_id,
                       v.published_at < comply.v15_installed_on() as legacy
                from comply.catalog_version v
                where not exists (select 1 from comply.catalog_diff d where d.to_catalog_version_id = v.catalog_version_id)
                order by v.published_at, v.catalog_version_id
                """).query((rs, n) -> new VersionToBackfill(new CatalogVersionId(rs.getString(1)),
                        rs.getString(2) == null ? null : new CatalogVersionId(rs.getString(2)), rs.getBoolean(3))).list();
    }

    @Override
    public List<UUID> memberRunIds(CatalogVersionId id) {
        return jdbc.sql("select run_id from comply.catalog_version_member where catalog_version_id = :id order by run_id")
                .param("id", id.value()).query(UUID.class).list();
    }
}
