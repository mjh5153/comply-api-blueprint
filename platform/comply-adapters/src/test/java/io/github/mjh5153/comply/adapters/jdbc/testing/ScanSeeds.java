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
                    "select catalog_version_id, version from comply.current_published for update").query().singleRow();
            String previous = (String) pointer.get("catalog_version_id");
            long pointerVersion = (Long) pointer.get("version");
            jdbc.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, "
                    + "published_at) values (:c, :d, :prev, 'scan-seeds', now())")
                    .param("c", catalog).param("d", base.draftId()).param("prev", previous).update();
            jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                    + "values (:r, :c, :n)").param("r", ruleset).param("c", catalog)
                    .param("n", unitLocators.size()).update();
            for (int i = 0; i < unitLocators.size(); i++) {
                UUID ruleId = UUID.randomUUID();
                jdbc.sql("""
                        insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator,
                            predicate, predicate_hash, supporting_locators, created_at)
                        values (:id, :r, :p, :u, cast(:predicate as jsonb), :h, array[:u], now())""")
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

    /** An operating context version with no facts. Returns its id. */
    public static UUID context(JdbcClient jdbc, TenantId tenant) {
        UUID id = UUID.randomUUID();
        jdbc.sql("insert into comply.operating_context_version (tenant_id, context_version_id, supersedes, "
                + "content_hash, created_at) values (:t, :id, null, :h, now())")
                .param("t", tenant.value()).param("id", id).param("h", randomHash()).update();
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

    public static String randomHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
