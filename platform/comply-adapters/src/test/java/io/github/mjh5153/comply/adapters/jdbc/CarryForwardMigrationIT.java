package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

@Implements({"RKG-05", "RKG-06", "RKG-07", "RKG-13"})
class CarryForwardMigrationIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    @Test
    @Tag("RKG-07")
    void RKG07_catalogRuleHasLineageColumnsAndTheAppendOnlyTriggerIsEnabled() {
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("""
                select column_name || ':' || is_nullable from information_schema.columns
                where table_schema = 'comply' and table_name = 'catalog_rule'
                  and column_name in ('run_id', 'origin', 'carried_from') order by column_name""")
                .query(String.class).list())
                .containsExactly("carried_from:YES", "origin:NO", "run_id:NO");
        assertThat(admin.sql("""
                select tgenabled from pg_trigger
                where tgrelid = 'comply.catalog_rule'::regclass and tgname = 'catalog_rule_append_only'""")
                .query(String.class).single()).isEqualTo("O");
        assertThat(admin.sql("""
                select count(*) from pg_constraint
                where conrelid = 'comply.catalog_rule'::regclass and conname = 'catalog_rule_proposal_id_key'""")
                .query(Integer.class).single()).isZero();
    }

    @Test
    @Tag("RKG-05")
    void RKG05_aRulesetHoldsAtMostOneRulePerUnitLocator() {
        assertThat(DB.admin().sql("""
                select indexdef from pg_indexes where schemaname = 'comply' and indexname = 'catalog_rule_one_per_unit'""")
                .query(String.class).single()).contains("UNIQUE").contains("(ruleset_version_id, unit_locator)");
    }

    @Test
    @Tag("RKG-06")
    void RKG06_carryDecisionsAreAppendOnlyAndInvisibleToTenantRoles() {
        JdbcClient admin = DB.admin();
        assertThat(admin.sql("""
                select string_agg(grantee || ':' || privilege_type, ',' order by grantee, privilege_type)
                from information_schema.role_table_grants
                where table_schema = 'comply' and table_name = 'rule_carry_decision'
                  and grantee in ('api_rw', 'publisher', 'worker_rw', 'ingestion_rw', 'outbox_relay', 'data_disposer')""")
                .query(String.class).single()).isEqualTo("api_rw:INSERT,api_rw:SELECT,publisher:SELECT");
        assertThat(admin.sql("""
                select count(*) from pg_trigger where tgrelid = 'comply.rule_carry_decision'::regclass
                  and tgname in ('rule_carry_decision_append_only', 'rule_carry_decision_no_truncate')""")
                .query(Integer.class).single()).isEqualTo(2);
        // Row immutability is asserted with a real decision row in the Task 5 repository IT.
    }

    @Test
    @Tag("RKG-06")
    @Tag("RKG-13")
    void RKG06_RKG13_reviewDecisionAcceptsTheNewFindingCodes() {
        String def = DB.admin().sql("""
                select pg_get_constraintdef(oid) from pg_constraint
                where conrelid = 'comply.review_decision'::regclass and conname = 'review_decision_findings_known'""")
                .query(String.class).single();
        assertThat(def).contains("CARRY_DECISION_MISSING").contains("RULE_UNIT_AMBIGUOUS").contains("STALE_COPY");
    }
}
