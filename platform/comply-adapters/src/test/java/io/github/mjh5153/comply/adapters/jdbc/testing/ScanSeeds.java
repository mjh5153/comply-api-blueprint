package io.github.mjh5153.comply.adapters.jdbc.testing;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Seeds a published ruleset and the pinned inputs of a scan (context, scope, scan) for the scan path ITs. The insert
 * helpers take the caller's JdbcClient so a test chooses whether the row is written by the superuser or under a role.
 */
@Implements({"INV-02", "DATA-13", "SCAN-15"})
public final class ScanSeeds {
    /** A past date keeps seeded versions out of the publisher's per-day catalog version numbering. */
    private static final AtomicInteger SEQUENCE = new AtomicInteger(5_000);

    /** The ids of one published ruleset; ruleIds are in the order of the unit locators it was published from. */
    public record Published(String catalogVersionId, String rulesetVersionId, List<UUID> ruleIds) {
    }

    private ScanSeeds() {
    }

    /**
     * Publishes one catalog version and ruleset holding one rule per unit locator, through the publisher role in one
     * transaction (the deferred rule count guard needs the version, the rules and the commit together), and advances
     * comply.current_published to it, so a scan created afterwards pins the newest published ruleset. Each rule comes
     * from its own ACCEPTED proposal of one draft.
     */
    public static Published publishedRuleset(PostgresTestDatabase db, List<String> predicatesJson,
            List<String> unitLocators) {
        if (predicatesJson.size() != unitLocators.size() || unitLocators.isEmpty()) {
            throw new IllegalArgumentException("one predicate per unit locator, at least one");
        }
        AgentSeeds.Staged base = AgentSeeds.stagedProposal(db, "AI_PROPOSED");
        List<UUID> proposals = new ArrayList<>();
        boolean baseUsed = false;
        for (String locator : unitLocators) {
            if (!baseUsed && locator.equals("nist:ac-1")) {
                // The staged proposal already covers this unit (one proposal per draft, run and unit).
                baseUsed = true;
                AgentSeeds.acceptProposal(db, base);
                proposals.add(base.proposalId());
                continue;
            }
            UUID proposal = UUID.randomUUID();
            // Same draft, run and inference as the staged proposal; only the unit locator differs.
            db.admin().sql("""
                    insert into comply.rule_proposal(proposal_id, draft_id, agent_run_id, unit_locator, status,
                        version, body, body_hash, findings, inference_ids, staged_at)
                    select :new, draft_id, agent_run_id, :locator, 'AI_PROPOSED', 0, body, body_hash, findings,
                        inference_ids, staged_at
                    from comply.rule_proposal where proposal_id = :base""")
                    .param("new", proposal).param("locator", locator).param("base", base.proposalId()).update();
            AgentSeeds.acceptProposal(db, new AgentSeeds.Staged(base.draftId(), base.runId(), proposal));
            proposals.add(proposal);
        }
        int n = SEQUENCE.incrementAndGet();
        String catalog = "catalog_2020_01_01_" + n;
        String ruleset = "ruleset_2020_01_01_" + n;
        List<UUID> ruleIds = new ArrayList<>();
        DataSource publisher = db.loginAs("publisher").dataSource();
        new TransactionTemplate(new DataSourceTransactionManager(publisher)).executeWithoutResult(tx -> {
            JdbcClient jdbc = JdbcClient.create(publisher);
            // The publish path locks the pointer, chains the new version to the current one and moves it by
            // compare-and-set (JdbcPublicationTx); this does the same so a later scan pins the newest ruleset.
            Map<String, Object> pointer = jdbc.sql(
                    "select catalog_version_id, ruleset_version_id, version from comply.current_published for update").query().singleRow();
            String previous = (String) pointer.get("catalog_version_id");
            long pointerVersion = (Long) pointer.get("version");
            jdbc.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, "
                    + "published_at) values (:c, :d, :prev, 'scan-seeds', now())")
                    .param("c", catalog).param("d", base.draftId()).param("prev", previous).update();
            jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                    + "values (:r, :c, :n)").param("r", ruleset).param("c", catalog)
                    .param("n", unitLocators.size()).update();
            // V16 (RKG-16): a publisher commit that adds a catalog version must add its diff (all zeros here).
            jdbc.sql("""
                    insert into comply.catalog_diff (diff_id, to_catalog_version_id, from_catalog_version_id,
                        to_ruleset_version_id, from_ruleset_version_id, normalizer_version, content_hash, unit_added,
                        unit_removed, unit_text_changed, unit_format_only, unit_moved, rule_new, rule_carried,
                        rule_changed, rule_reaccepted, rule_retired, rule_not_carried, candidate_count, computed_at,
                        source)
                    values (:id, :c, :fc, :r, :fr, 1, :h, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, now(), 'PUBLISH')""")
                    .param("id", UUID.randomUUID()).param("c", catalog).param("fc", previous).param("r", ruleset)
                    .param("fr", previous == null ? null : pointer.get("ruleset_version_id"))
                    .param("h", "sha256:" + "0".repeat(64)).update();
            for (int i = 0; i < unitLocators.size(); i++) {
                UUID ruleId = UUID.randomUUID();
                jdbc.sql("""
                        insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator,
                            predicate, predicate_hash, supporting_locators, created_at, run_id, origin)
                        values (:id, :r, :p, :u, cast(:predicate as jsonb), :h, array[:u], now(),
                            (select d.run_id from comply.rule_proposal rp join comply.catalog_draft d on d.draft_id = rp.draft_id where rp.proposal_id = :p), 'ACCEPTED')""")
                        .param("id", ruleId).param("r", ruleset).param("p", proposals.get(i))
                        .param("u", unitLocators.get(i)).param("predicate", predicatesJson.get(i))
                        .param("h", randomHash()).update();
                ruleIds.add(ruleId);
            }
            jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) "
                    + "values (:c, 'PUBLISHED', now())").param("c", catalog).update();
            if (previous != null) {
                jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) "
                        + "values (:c, 'SUPERSEDED', now())").param("c", previous).update();
            }
            int moved = jdbc.sql("""
                    update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                        version = version + 1
                    where version = :expected""")
                    .param("c", catalog).param("r", ruleset).param("expected", pointerVersion).update();
            if (moved != 1) {
                throw new IllegalStateException("current_published moved while seeding a ruleset");
            }
        });
        return new Published(catalog, ruleset, ruleIds);
    }

    /**
     * Gives a published catalog version the normalized units its rules cite, so an evidence bundle can be built from
     * it: one new SUCCEEDED normalization run holding one CONTROL unit per locator, and one catalog_version_member
     * row. Additive: {@link #publishedRuleset} is unchanged, and a test that never builds a bundle need not call this.
     * The run uses {@link ReviewSeeds#REQUEST_KEY}, so a later seeded publication replaces it rather than adding a
     * second member with the same locators (RKG-0 refuses crawler member runs that disagree on a locator's text).
     */
    public static UUID withUnits(PostgresTestDatabase db, Published published, List<String> unitLocators) {
        UUID run = UUID.randomUUID();
        db.admin().sql("""
                insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                    parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                    processed_at)
                values (:run, 'nist-sp-800-53-r5', :request, :hash, 'oscal-catalog-json', 1, 'canonical/1', :registry,
                    'SUCCEEDED', null, :count, now())""")
                .param("run", run).param("request", ReviewSeeds.REQUEST_KEY)
                .param("hash", randomHash()).param("registry", randomHash()).param("count", unitLocators.size())
                .update();
        int ordinal = 1;
        for (String locator : unitLocators) {
            db.admin().sql("""
                    insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                    values (:run, :locator, null, :ordinal, 'CONTROL', cast(:body as jsonb))""")
                    .param("run", run).param("locator", locator).param("ordinal", ordinal++)
                    .param("body", "{\"title\":\"unit " + locator + "\"}").update();
        }
        db.admin().sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:c, :r)")
                .param("c", published.catalogVersionId()).param("r", run).update();
        return run;
    }

    /** An operating context version with no facts. Returns its id. */
    public static UUID context(JdbcClient jdbc, TenantId tenant) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into comply.operating_context_version (tenant_id, context_version_id, supersedes, "
                + "content_hash, created_at) values (:t, :id, null, :h, now())")
                .param("t", tenant.value()).param("id", id).param("h", randomHash()).update();
        return id;
    }

    /**
     * Like {@link #context} but its stored hash is the real hash of an empty assertion list, so the domain can
     * rebuild it (a worker reads the context back through the domain's own integrity check).
     */
    public static UUID readableContext(JdbcClient jdbc, TenantId tenant) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into comply.operating_context_version (tenant_id, context_version_id, supersedes, "
                + "content_hash, created_at) values (:t, :id, null, :h, now())")
                .param("t", tenant.value()).param("id", id)
                .param("h", io.github.mjh5153.comply.scan.domain.OperatingContextVersion.hashOf(List.of()).value())
                .update();
        return id;
    }

    /** Like {@link #scope}, including the prefix {@code nist} and nothing else, with its real hash. */
    public static UUID readableScope(JdbcClient jdbc, TenantId tenant, UUID contextVersionId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into comply.assessment_scope_version (tenant_id, scope_version_id, context_version_id, "
                + "supersedes, content_hash, created_at) values (:t, :id, :c, null, :h, now())")
                .param("t", tenant.value()).param("id", id).param("c", contextVersionId)
                .param("h", io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion
                        .hashOf(List.of("nist"), List.of(), List.of()).value())
                .update();
        jdbc.sql("insert into comply.scope_regulation (tenant_id, scope_version_id, prefix, included) "
                + "values (:t, :id, 'nist', true)").param("t", tenant.value()).param("id", id).update();
        return id;
    }

    /** An assessment scope version over the given context, with no regulations or items. Returns its id. */
    public static UUID scope(JdbcClient jdbc, TenantId tenant, UUID contextVersionId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into comply.assessment_scope_version (tenant_id, scope_version_id, context_version_id, "
                + "supersedes, content_hash, created_at) values (:t, :id, :c, null, :h, now())")
                .param("t", tenant.value()).param("id", id).param("c", contextVersionId).param("h", randomHash())
                .update();
        return id;
    }

    /** A scan in ACCEPTED at version 0, pinned to the given inputs and published ruleset. Returns its id. */
    public static UUID scan(JdbcClient jdbc, TenantId tenant, UUID contextVersionId, UUID scopeVersionId,
            Published published) {
        return scan(jdbc, tenant, contextVersionId, scopeVersionId, published.catalogVersionId(),
                published.rulesetVersionId());
    }

    /** As above with explicit catalog and ruleset ids, for the tests that bind them wrongly on purpose. */
    public static UUID scan(JdbcClient jdbc, TenantId tenant, UUID contextVersionId, UUID scopeVersionId,
            String catalogVersionId, String rulesetVersionId) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                insert into comply.scan (tenant_id, scan_id, status, version, resume_status, context_version_id,
                    scope_version_id, catalog_version_id, ruleset_version_id, engine_version, fingerprint,
                    options_hash, accepted_at, status_changed_at)
                values (:t, :id, 'ACCEPTED', 0, null, :c, :s, :cv, :rv, 'engine/1', :f, :o, now(), now())""")
                .param("t", tenant.value()).param("id", id).param("c", contextVersionId).param("s", scopeVersionId)
                .param("cv", catalogVersionId).param("rv", rulesetVersionId).param("f", randomHash())
                .param("o", randomHash()).update();
        return id;
    }

    /**
     * Moves the scan to COMPLETED through the legal path, one version step per move (the transition trigger fires for
     * the superuser too), then stores a result of {@code ruleCount} APPLICABLE rules taken from the scan's own
     * ruleset, each with a one-node trace and the rule's unit locator. Pass the superuser's JdbcClient.
     */
    public static void completedResult(JdbcClient owner, TenantId tenant, UUID scanId, int ruleCount) {
        List<String> path = List.of("ACCEPTED", "QUEUED", "EVALUATING", "RETRIEVING_EVIDENCE", "PERSISTING",
                "COMPLETED");
        String current = owner.sql("select status from comply.scan where tenant_id = :t and scan_id = :s")
                .param("t", tenant.value()).param("s", scanId).query(String.class).single();
        int from = path.indexOf(current);
        if (from < 0) {
            throw new IllegalStateException("scan cannot be completed from " + current);
        }
        for (int i = from + 1; i < path.size(); i++) {
            boolean last = i == path.size() - 1;
            int moved = owner.sql("""
                    update comply.scan set status = :next, version = version + 1, status_changed_at = now(),
                        completed_at = case when :last then now() else null end
                    where tenant_id = :t and scan_id = :s""")
                    .param("next", path.get(i)).param("last", last).param("t", tenant.value()).param("s", scanId)
                    .update();
            if (moved != 1) {
                throw new IllegalStateException("scan not found");
            }
        }
        int inserted = owner.sql("""
                insert into comply.applicability_result (tenant_id, scan_id, rule_id, predicate_hash, result, value,
                    review_status, trace, matched, unmatched, facts_used, missing_facts, locators, engine_version,
                    evaluated_at)
                select :t, :s, r.rule_id, r.predicate_hash, 'APPLICABLE', 'TRUE', 'NOT_REQUIRED',
                    '{"path":"$","op":"all","value":"TRUE","factsRead":[],"children":[]}'::jsonb,
                    array[]::text[], array[]::text[], array[]::text[], array[]::text[], array[r.unit_locator],
                    'engine/1', now()
                from comply.scan sc
                join comply.catalog_rule r on r.ruleset_version_id = sc.ruleset_version_id
                where sc.tenant_id = :t and sc.scan_id = :s
                order by r.rule_id limit :n""")
                .param("t", tenant.value()).param("s", scanId).param("n", ruleCount).update();
        if (inserted != ruleCount) {
            throw new IllegalStateException("the scan's ruleset has fewer than " + ruleCount + " rules");
        }
        owner.sql("""
                insert into comply.scan_result (tenant_id, scan_id, rule_count, applicable_count,
                    not_applicable_count, exempt_count, out_of_scope_count, requires_more_information_count,
                    potentially_applicable_count, content_hash, evidence_bundle_hash, engine_version, evaluated_at)
                values (:t, :s, :n, :n, 0, 0, 0, 0, 0, :h1, :h2, 'engine/1', now())""")
                .param("t", tenant.value()).param("s", scanId).param("n", ruleCount)
                .param("h1", randomHash()).param("h2", randomHash()).update();
    }

    /**
     * Drives every non-terminal scan of every tenant to CANCELLED through the legal path (any state, then
     * CANCEL_REQUESTED, then CANCELLED), so the trigger-kept global active count falls back to zero. The counter has no
     * DELETE branch, so removing rows would leave it too high. Pass the superuser's JdbcClient.
     */
    public static int retireActiveScans(JdbcClient owner) {
        owner.sql("""
                update comply.scan set status = 'CANCEL_REQUESTED', version = version + 1, resume_status = null,
                    status_changed_at = now()
                where status not in ('COMPLETED', 'CANCELLED', 'FAILED_PERMANENT', 'EXPIRED', 'CANCEL_REQUESTED')""")
                .update();
        return owner.sql("""
                update comply.scan set status = 'CANCELLED', version = version + 1, status_changed_at = now()
                where status = 'CANCEL_REQUESTED'""").update();
    }

    public static String randomHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
