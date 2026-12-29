package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.AgentSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The database guards that bind even the publisher role: a rule is published only from an ACCEPTED proposal of the
 * ruleset's own draft and unit, and a ruleset's count equals its rules at commit (P3b decisions 18 and 19).
 */
@Implements({"NORM-13", "AC-05", "INV-01", "RKG-07"})
class PublisherRuleGuardsIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String NO_ACCEPTED_PROPOSAL = "catalog_rule needs an accepted proposal of its draft";
    static final String COUNT_MISMATCH = "ruleset_version rule_count does not match its rules";
    /** A past date keeps these rows out of the publisher's per-day catalog version numbering. */
    static final AtomicInteger SEQUENCE = new AtomicInteger(1_000);

    final DataSource publisher = DB.loginAs("publisher").dataSource();

    /** Catalog and ruleset version ids that match each other and are unique within the test JVM. */
    record Ids(String catalog, String ruleset) {
        static Ids next() {
            int n = SEQUENCE.incrementAndGet();
            return new Ids("catalog_2020_01_01_" + n, "ruleset_2020_01_01_" + n);
        }
    }

    void asPublisher(Consumer<JdbcClient> work) {
        new TransactionTemplate(new DataSourceTransactionManager(publisher))
                .executeWithoutResult(tx -> work.accept(JdbcClient.create(publisher)));
    }

    static void insertVersions(JdbcClient jdbc, Ids ids, UUID draft, int ruleCount) {
        jdbc.sql("insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by, published_at) "
                + "values (:c, :d, null, 'publisher-it', now())").param("c", ids.catalog()).param("d", draft).update();
        jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                + "values (:r, :c, :n)").param("r", ids.ruleset()).param("c", ids.catalog()).param("n", ruleCount).update();
        insertEmptyDiff(jdbc, ids.catalog(), ids.ruleset(), null, null);
    }

    /** V16 (RKG-16): a publisher commit that adds a catalog version must add its diff; this one is all zeros. */
    static void insertEmptyDiff(JdbcClient jdbc, String catalogId, String rulesetId, String fromCatalog,
            String fromRuleset) {
        jdbc.sql("""
                insert into comply.catalog_diff (diff_id, to_catalog_version_id, from_catalog_version_id,
                    to_ruleset_version_id, from_ruleset_version_id, normalizer_version, content_hash, unit_added,
                    unit_removed, unit_text_changed, unit_format_only, unit_moved, rule_new, rule_carried,
                    rule_changed, rule_reaccepted, rule_retired, rule_not_carried, candidate_count, computed_at,
                    source)
                values (:id, :c, :fc, :r, :fr, 1, :h, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, now(), 'PUBLISH')""")
                .param("id", UUID.randomUUID()).param("c", catalogId).param("fc", fromCatalog)
                .param("r", rulesetId).param("fr", fromRuleset).param("h", "sha256:" + "0".repeat(64)).update();
    }

    static void insertRule(JdbcClient jdbc, Ids ids, UUID proposal, String locator) {
        jdbc.sql("""
                insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator, predicate,
                    predicate_hash, supporting_locators, created_at, run_id, origin)
                values (:id, :r, :p, :u, cast('{"always":true}' as jsonb), :h, array[:u], now(),
                    (select d.run_id from comply.rule_proposal rp join comply.catalog_draft d on d.draft_id = rp.draft_id where rp.proposal_id = :p), 'ACCEPTED')""")
                .param("id", UUID.randomUUID()).param("r", ids.ruleset()).param("p", proposal).param("u", locator)
                .param("h", "sha256:" + "0".repeat(64)).update();
    }

    /** As {@link #insertRule}, with an explicit run_id instead of the proposal's draft's run. */
    static void insertRuleInRun(JdbcClient jdbc, Ids ids, UUID proposal, String locator, UUID run) {
        jdbc.sql("""
                insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator, predicate,
                    predicate_hash, supporting_locators, created_at, run_id, origin)
                values (:id, :r, :p, :u, cast('{"always":true}' as jsonb), :h, array[:u], now(), :run, 'ACCEPTED')""")
                .param("id", UUID.randomUUID()).param("r", ids.ruleset()).param("p", proposal).param("u", locator)
                .param("h", "sha256:" + "0".repeat(64)).param("run", run).update();
    }

    static UUID normalizationRun(UUID draft) {
        return DB.admin().sql("select run_id from comply.catalog_draft where draft_id = :d").param("d", draft)
                .query(UUID.class).single();
    }

    static void assertRefused(Runnable action, String sqlState, String message) {
        assertThatThrownBy(action::run).rootCause().isInstanceOf(SQLException.class)
                .hasMessageContaining(message)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo(sqlState));
    }

    @Test
    @Tag("NORM-13")
    @Tag("AC-05")
    void NORM13_AC05_thePublisherCannotPublishARuleForAProposalThatIsNotAccepted() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        Ids ids = Ids.next();
        assertRefused(() -> asPublisher(jdbc -> {
            insertVersions(jdbc, ids, staged.draftId(), 1);
            insertRule(jdbc, ids, staged.proposalId(), "nist:ac-1");
        }), "42501", NO_ACCEPTED_PROPOSAL);
    }

    @Test
    @Tag("NORM-13")
    @Tag("AC-05")
    void NORM13_AC05_thePublisherCannotPublishAnAcceptedProposalOfAnotherDraft() {
        AgentSeeds.Staged other = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, other);
        AgentSeeds.Staged own = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        Ids ids = Ids.next();
        assertRefused(() -> asPublisher(jdbc -> {
            insertVersions(jdbc, ids, own.draftId(), 1);
            insertRule(jdbc, ids, other.proposalId(), "nist:ac-1");
        }), "42501", NO_ACCEPTED_PROPOSAL);
    }

    @Test
    @Tag("NORM-13")
    @Tag("AC-05")
    void NORM13_AC05_thePublisherCannotChangeTheUnitLocatorOfAnAcceptedProposal() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, staged);
        Ids ids = Ids.next();
        assertRefused(() -> asPublisher(jdbc -> {
            insertVersions(jdbc, ids, staged.draftId(), 1);
            insertRule(jdbc, ids, staged.proposalId(), "nist:ac-2");
        }), "42501", NO_ACCEPTED_PROPOSAL);
    }

    /** V15 (RKG-07): base rules are found by run_id, so an ACCEPTED rule must carry its own draft's run. */
    @Test
    @Tag("RKG-07")
    void RKG07_thePublisherCannotPublishAnAcceptedRuleUnderAnotherRun() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, staged);
        AgentSeeds.Staged other = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        Ids ids = Ids.next();
        assertRefused(() -> asPublisher(jdbc -> {
            insertVersions(jdbc, ids, staged.draftId(), 1);
            insertRuleInRun(jdbc, ids, staged.proposalId(), "nist:ac-1", normalizationRun(other.draftId()));
        }), "42501", "catalog_rule needs an accepted proposal of its draft, in its run");
        Ids own = Ids.next();
        asPublisher(jdbc -> {
            insertVersions(jdbc, own, staged.draftId(), 1);
            insertRuleInRun(jdbc, own, staged.proposalId(), "nist:ac-1", normalizationRun(staged.draftId()));
        });
    }

    @Test
    @Tag("NORM-13")
    @Tag("INV-01")
    void NORM13_INV01_aRulesetWhoseCountDiffersFromItsRulesIsRefusedAtCommit() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, staged);
        Ids tooMany = Ids.next();
        assertRefused(() -> asPublisher(jdbc -> insertVersions(jdbc, tooMany, staged.draftId(), 1)),
                "23514", COUNT_MISMATCH);
        Ids tooFew = Ids.next();
        assertRefused(() -> asPublisher(jdbc -> {
            insertVersions(jdbc, tooFew, staged.draftId(), 0);
            insertRule(jdbc, tooFew, staged.proposalId(), "nist:ac-1");
        }), "23514", COUNT_MISMATCH);
        assertThat(DB.admin().sql("select count(*) from comply.ruleset_version where ruleset_version_id in (:a, :b)")
                .param("a", tooMany.ruleset()).param("b", tooFew.ruleset()).query(Long.class).single()).isZero();
    }

    @Test
    @Tag("NORM-13")
    @Tag("AC-05")
    @Tag("INV-01")
    void NORM13_AC05_INV01_aMatchingRuleOfAnAcceptedProposalPublishes() {
        AgentSeeds.Staged staged = AgentSeeds.stagedProposal(DB, "AI_PROPOSED");
        AgentSeeds.acceptProposal(DB, staged);
        Ids ids = Ids.next();
        asPublisher(jdbc -> {
            insertVersions(jdbc, ids, staged.draftId(), 1);
            insertRule(jdbc, ids, staged.proposalId(), "nist:ac-1");
        });
        assertThat(DB.admin().sql("select count(*) from comply.catalog_rule where ruleset_version_id = :r")
                .param("r", ids.ruleset()).query(Long.class).single()).isEqualTo(1L);
    }
}
