package io.github.mjh5153.comply.adapters.jdbc;

import static io.github.mjh5153.comply.adapters.jdbc.SchemaIT.INSERT_OUTBOX;
import static io.github.mjh5153.comply.adapters.jdbc.SchemaIT.inTenant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** DEC-RELAY-ROLE: the relay sees every tenant's outbox and can only stamp published_at, once. */
@Implements({"DEC-RELAY-ROLE", "SEC-03"})
class OutboxRelayRoleIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();

    static TenantId tenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static UUID outbox(TenantId tenant) {
        UUID event = UUID.randomUUID();
        DB.admin().sql(INSERT_OUTBOX).param("t", tenant.value()).param("e", event).update();
        return event;
    }

    static void assertRefused(Runnable action, String sqlState, String message) {
        assertThatThrownBy(action::run).rootCause().isInstanceOf(SQLException.class)
                .hasMessageContaining(message)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo(sqlState));
    }

    @Test
    @Tag("DEC-RELAY-ROLE")
    @Tag("SEC-03")
    void DECRELAYROLE_SEC03_theRelayRoleReadsEveryTenantsOutboxAndCanOnlySetPublishedAt() {
        TenantId a = tenant();
        TenantId b = tenant();
        UUID eventA = outbox(a);
        UUID eventB = outbox(b);
        // No tenant is set on this connection: the role sees across tenants by policy, not by context.
        JdbcClient relay = JdbcClient.create(DB.loginAs("outbox_relay").dataSource());

        assertThat(relay.sql("select count(*) from comply.outbox_event where event_id in (:a, :b) "
                + "and published_at is null").param("a", eventA).param("b", eventB).query(Long.class).single())
                .isEqualTo(2);
        assertThat(relay.sql("update comply.outbox_event set published_at = now() where event_id = :e")
                .param("e", eventA).update()).isEqualTo(1);
        assertRefused(() -> relay.sql("update comply.outbox_event set published_at = now() where event_id = :e")
                .param("e", eventA).update(), "42501", "published once");
        assertRefused(() -> relay.sql("update comply.outbox_event set payload = '{\"x\":1}'::jsonb "
                + "where event_id = :e").param("e", eventB).update(), "42501", "permission denied");
        assertRefused(() -> relay.sql(INSERT_OUTBOX).param("t", a.value()).param("e", UUID.randomUUID()).update(),
                "42501", "permission denied");
        assertRefused(() -> relay.sql("delete from comply.outbox_event where event_id = :e").param("e", eventB)
                .update(), "42501", "permission denied");
        for (String table : List.of("scan", "tenant", "fact_assertion", "tenant_audit_event", "catalog_rule")) {
            assertRefused(() -> relay.sql("select count(*) from comply." + table).query(Long.class).single(),
                    "42501", "permission denied");
        }
        assertThat(DB.admin().sql("select rolcanlogin::text || ',' || rolsuper::text || ',' || rolbypassrls::text "
                + "from pg_roles where rolname = 'outbox_relay'").query(String.class).single())
                .isEqualTo("false,false,false");
    }

    @Test
    @Tag("DEC-RELAY-ROLE")
    void DECRELAYROLE_theApiCanPublishItsOwnRowOnceAndNeverAnotherTenants() {
        TenantId a = tenant();
        TenantId b = tenant();
        UUID eventA = outbox(a);
        UUID eventB = outbox(b);
        Login api = DB.loginAs("api_rw");
        String publish = "update comply.outbox_event set published_at = now() where event_id = :e";

        int own = inTenant(api, a, jdbc -> jdbc.sql(publish).param("e", eventA).update());
        int other = inTenant(api, a, jdbc -> jdbc.sql(publish).param("e", eventB).update());
        assertThat(own).isEqualTo(1);
        assertThat(other).isZero();
        assertThat(DB.admin().sql("select published_at is null from comply.outbox_event where event_id = :e")
                .param("e", eventB).query(Boolean.class).single()).isTrue();
        assertRefused(() -> inTenant(api, a, jdbc -> jdbc.sql(publish).param("e", eventA).update()), "42501",
                "published once");
    }
}
