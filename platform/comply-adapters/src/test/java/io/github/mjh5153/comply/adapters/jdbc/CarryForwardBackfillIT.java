package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * RKG-07 on data: a scratch database migrated to V14, holding rulesets published the pre-V15 way (each ruleset only the
 * accepted rules of its own draft), is migrated to V15. The backfill must give every legacy rule its draft's run and
 * origin ACCEPTED, leave the append-only trigger enabled, and satisfy V15's constraints and indexes. A ruleset with two
 * rules for one locator must fail V15 as a whole.
 */
@Implements({"RKG-07"})
class CarryForwardBackfillIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    /** One legacy publication: its run, its draft and the run each of its rules came from, by locator. */
    record Published(UUID runId, UUID draftId, String catalogVersionId, String rulesetVersionId) {
    }

    @Test
    @Tag("RKG-07")
    void RKG07_theBackfillGivesLegacyRulesTheirDraftsRunAndOriginAcceptedAndKeepsTheTriggerEnabled() {
        Login login = MigrationRollbackIT.scratchDatabase("cf_backfill");
        MigrationRollbackIT.migrate(login, 14);
        Legacy legacy = new Legacy(login);
        // Two sources, published one after the other the pre-V15 way: the second ruleset dropped the first's rules.
        Published a = legacy.publish("req-a", List.of("nist:ac-1", "nist:ac-2"), false);
        Published b = legacy.publish("req-b", List.of("nist:ac-3"), false);

        MigrationRollbackIT.migrate(login, 15);

        JdbcClient jdbc = legacy.jdbc;
        assertThat(jdbc.sql("""
                        select unit_locator || '|' || ruleset_version_id || '|' || run_id || '|' || origin || '|'
                               || coalesce(carried_from::text, 'null')
                        from comply.catalog_rule order by unit_locator""").query(String.class).list())
                .containsExactly(
                        "nist:ac-1|" + a.rulesetVersionId() + "|" + a.runId() + "|ACCEPTED|null",
                        "nist:ac-2|" + a.rulesetVersionId() + "|" + a.runId() + "|ACCEPTED|null",
                        "nist:ac-3|" + b.rulesetVersionId() + "|" + b.runId() + "|ACCEPTED|null");
        // The join the backfill used, read back: every rule's run is its accepted proposal's draft's run.
        assertThat(jdbc.sql("""
                        select count(*) from comply.catalog_rule c
                        join comply.rule_proposal p on p.proposal_id = c.proposal_id
                        join comply.catalog_draft d on d.draft_id = p.draft_id
                        where c.run_id is distinct from d.run_id""").query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                        select tgenabled from pg_trigger
                        where tgrelid = 'comply.catalog_rule'::regclass and tgname = 'catalog_rule_append_only'""")
                .query(String.class).single()).isEqualTo("O");
        assertThatThrownBy(() -> jdbc.sql("update comply.catalog_rule set origin = 'CARRIED_IDENTICAL'").update())
                .rootCause().hasMessageContaining("append-only");
        assertThat(jdbc.sql("""
                        select conname || ':' || convalidated from pg_constraint
                        where conrelid = 'comply.catalog_rule'::regclass
                          and conname in ('catalog_rule_carried_iff_not_accepted', 'catalog_rule_rule_proposal_key')
                        order by conname""").query(String.class).list())
                .containsExactly("catalog_rule_carried_iff_not_accepted:true", "catalog_rule_rule_proposal_key:true");
        assertThat(jdbc.sql("""
                        select column_name || ':' || is_nullable from information_schema.columns
                        where table_schema = 'comply' and table_name = 'catalog_rule'
                          and column_name in ('run_id', 'origin', 'carried_from') order by column_name""")
                .query(String.class).list()).containsExactly("carried_from:YES", "origin:NO", "run_id:NO");
        assertThat(jdbc.sql("""
                        select indexname from pg_indexes where schemaname = 'comply' and tablename = 'catalog_rule'
                          and indexname in ('catalog_rule_one_per_unit', 'catalog_rule_by_run', 'catalog_rule_by_proposal')
                        order by indexname""").query(String.class).list())
                .containsExactly("catalog_rule_by_proposal", "catalog_rule_by_run", "catalog_rule_one_per_unit");
        assertThat(jdbc.sql("select count(*) from comply.flyway_schema_history where version = '15' and success")
                .query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    @Tag("RKG-07")
    void RKG07_aLegacyRulesetWithTwoRulesForOneLocatorFailsV15AndLeavesV14InPlace() {
        Login login = MigrationRollbackIT.scratchDatabase("cf_backfill_dup");
        MigrationRollbackIT.migrate(login, 14);
        Legacy legacy = new Legacy(login);
        legacy.publish("req-a", List.of("nist:ac-1"), true);

        assertThatThrownBy(() -> MigrationRollbackIT.migrate(login, 15)).isInstanceOf(FlywayException.class)
                .hasMessageContaining("catalog_rule_one_per_unit");

        JdbcClient jdbc = legacy.jdbc;
        assertThat(jdbc.sql("select count(*) from comply.flyway_schema_history where version = '15' and success")
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                        select count(*) from information_schema.columns
                        where table_schema = 'comply' and table_name = 'catalog_rule' and column_name = 'run_id'""")
                .query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                        select tgenabled from pg_trigger
                        where tgrelid = 'comply.catalog_rule'::regclass and tgname = 'catalog_rule_append_only'""")
                .query(String.class).single()).isEqualTo("O");
    }

    /**
     * Publishes at V14 the way pre-V15 code did, as the container superuser on the scratch database, through every
     * V14 guard: proposals are staged undecided and accepted with their review decision; the ruleset holds only the
     * draft's accepted rules.
     */
    static final class Legacy {
        final DataSource dataSource;
        final JdbcClient jdbc;
        private String previousCatalog;
        private int sequence;

        Legacy(Login login) {
            this.dataSource = new Login(login.url(), DB.superuser().username(), DB.superuser().password()).dataSource();
            this.jdbc = JdbcClient.create(dataSource);
        }

        /** With duplicate, each locator gets two accepted proposals (two agent runs) and two rules in the ruleset. */
        Published publish(String requestKey, List<String> locators, boolean duplicate) {
            return new TransactionTemplate(new DataSourceTransactionManager(dataSource)).execute(tx -> {
                UUID run = UUID.randomUUID();
                UUID draft = UUID.randomUUID();
                jdbc.sql("""
                        insert into comply.normalization_run (run_id, source_id, request_key, content_hash, parser_id,
                            parser_version, canonical_schema_version, registry_hash, status, failure_reason, unit_count,
                            processed_at)
                        values (:run, 'nist-sp-800-53-r5', :request, :hash, 'oscal-catalog-json', 1, 'canonical/1',
                            :registry, 'SUCCEEDED', null, :count, now())""")
                        .param("run", run).param("request", requestKey).param("hash", randomHash())
                        .param("registry", randomHash()).param("count", locators.size() + 1).update();
                unit(run, "nist:catalog-" + requestKey, null, 1, "PART", "{\"name\":\"catalog\",\"uuid\":\"u\"}");
                for (int i = 0; i < locators.size(); i++) {
                    String id = locators.get(i).substring(locators.get(i).indexOf(':') + 1);
                    unit(run, locators.get(i), "nist:catalog-" + requestKey, i + 1, "CONTROL",
                            "{\"id\":\"" + id + "\",\"title\":\"T\",\"withdrawn\":false}");
                }
                jdbc.sql("insert into comply.catalog_draft (draft_id, run_id, state, version, created_at) "
                        + "values (:d, :r, 'DRAFT_PARSED', 0, now())").param("d", draft).param("r", run).update();
                advance(draft, "DRAFT_AI_PROPOSED");

                Map<UUID, String> accepted = new LinkedHashMap<>();
                for (int copy = 0; copy < (duplicate ? 2 : 1); copy++) {
                    UUID agentRun = agentRun(draft);
                    for (String locator : locators) {
                        accepted.put(acceptedProposal(draft, agentRun, locator), locator);
                    }
                }
                advance(draft, "VALIDATED");
                advance(draft, "HUMAN_APPROVED");

                sequence++;
                String catalog = "catalog_2020_02_02_" + sequence;
                String ruleset = "ruleset_2020_02_02_" + sequence;
                jdbc.sql("""
                        insert into comply.catalog_version (catalog_version_id, draft_id, previous_id, published_by,
                            published_at) values (:c, :d, :p, 'legacy-publisher', now())""")
                        .param("c", catalog).param("d", draft).param("p", previousCatalog).update();
                List<UUID> members = new ArrayList<>(previousCatalog == null ? List.of() : jdbc.sql("""
                                select m.run_id from comply.catalog_version_member m
                                join comply.normalization_run r on r.run_id = m.run_id
                                where m.catalog_version_id = :c and r.request_key <> :request""")
                        .param("c", previousCatalog).param("request", requestKey).query(UUID.class).list());
                members.add(run);
                for (UUID member : members) {
                    jdbc.sql("insert into comply.catalog_version_member (catalog_version_id, run_id) values (:c, :r)")
                            .param("c", catalog).param("r", member).update();
                }
                jdbc.sql("insert into comply.ruleset_version (ruleset_version_id, catalog_version_id, rule_count) "
                        + "values (:r, :c, :n)").param("r", ruleset).param("c", catalog).param("n", accepted.size())
                        .update();
                accepted.forEach((proposal, locator) -> jdbc.sql("""
                        insert into comply.catalog_rule (rule_id, ruleset_version_id, proposal_id, unit_locator, predicate,
                            predicate_hash, supporting_locators, created_at)
                        values (:id, :r, :p, :u, cast('{"fact":"nist.control_baseline","equals":"LOW"}' as jsonb), :h,
                            array[:u], now())""")
                        .param("id", UUID.randomUUID()).param("r", ruleset).param("p", proposal).param("u", locator)
                        .param("h", randomHash()).update());
                if (previousCatalog != null) {
                    jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) "
                            + "values (:c, 'SUPERSEDED', now())").param("c", previousCatalog).update();
                }
                jdbc.sql("insert into comply.catalog_version_status (catalog_version_id, status, recorded_at) "
                        + "values (:c, 'PUBLISHED', now())").param("c", catalog).update();
                jdbc.sql("""
                        update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                            version = version + 1""").param("c", catalog).param("r", ruleset).update();
                advance(draft, "PUBLISHED");
                previousCatalog = catalog;
                return new Published(run, draft, catalog, ruleset);
            });
        }

        private void unit(UUID run, String locator, String parent, int ordinal, String kind, String body) {
            jdbc.sql("""
                    insert into comply.normalized_unit (run_id, locator, parent_locator, ordinal, kind, body)
                    values (:run, :locator, :parent, :ordinal, :kind, cast(:body as jsonb))""")
                    .param("run", run).param("locator", locator).param("parent", parent).param("ordinal", ordinal)
                    .param("kind", kind).param("body", body).update();
        }

        private void advance(UUID draft, String state) {
            jdbc.sql("update comply.catalog_draft set state = :s, version = version + 1 where draft_id = :d")
                    .param("s", state).param("d", draft).update();
        }

        private UUID agentRun(UUID draft) {
            UUID agentRun = UUID.randomUUID();
            jdbc.sql("""
                    insert into comply.agent_run (agent_run_id, draft_id, scope_type, agent_type, agent_version,
                        tool_policy_version, state, iterations, budget_outcome, started_at, ended_at)
                    values (:run, :draft, 'SHARED_CATALOG', 'RULE_PROPOSAL_WORKFLOW', 1, 'tool-policy/1', 'STAGED', 0,
                        'WITHIN', now(), now())""").param("run", agentRun).param("draft", draft).update();
            return agentRun;
        }

        /** An inference, a proposal staged AI_PROPOSED, then accepted with its ACCEPT_PROPOSAL decision. */
        private UUID acceptedProposal(UUID draft, UUID agentRun, String locator) {
            UUID inference = UUID.randomUUID();
            jdbc.sql("""
                    insert into comply.inference_run (inference_id, agent_run_id, scope_type, stage, unit_locator,
                        model_id, prompt_version, input_hash, output_hash, schema_name, validation, status,
                        input_tokens, output_tokens, latency_ms, cost_micros, recorded_at)
                    values (:inference, :run, 'SHARED_CATALOG', 'RULE_PROPOSAL', :locator, 'scripted-model',
                        'rule-proposal.v1', :input, :output, 'rule-proposal/1', 'VALID', 'SUCCEEDED', 10, 10, 5, 1,
                        now())""")
                    .param("inference", inference).param("run", agentRun).param("locator", locator)
                    .param("input", randomHash()).param("output", randomHash()).update();
            UUID proposal = UUID.randomUUID();
            jdbc.sql("""
                    insert into comply.rule_proposal (proposal_id, draft_id, agent_run_id, unit_locator, status,
                        version, body, body_hash, findings, inference_ids, staged_at)
                    values (:p, :draft, :run, :locator, 'AI_PROPOSED', 0, '{"schemaVersion":"rule-proposal/1"}'::jsonb,
                        :bodyHash, '[]'::jsonb, array[cast(:inference as uuid)], now())""")
                    .param("p", proposal).param("draft", draft).param("run", agentRun).param("locator", locator)
                    .param("bodyHash", randomHash()).param("inference", inference.toString()).update();
            jdbc.sql("update comply.rule_proposal set status = 'ACCEPTED', version = 1 where proposal_id = :p")
                    .param("p", proposal).update();
            jdbc.sql("""
                    insert into comply.review_decision (decision_id, draft_id, action, outcome, subject_ref, role,
                        decided_at, reason, findings, artifact_type, proposal_id)
                    values (:id, :draft, 'ACCEPT_PROPOSAL', 'SUCCEEDED', 'legacy-reviewer', 'CATALOG_REVIEWER', now(),
                        'ENTAILED_AS_CITED', '{}', 'RULE_PROPOSAL', :p)""")
                    .param("id", UUID.randomUUID()).param("draft", draft).param("p", proposal).update();
            return proposal;
        }
    }

    static String randomHash() {
        return ContentHash.of(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8)).value();
    }
}
