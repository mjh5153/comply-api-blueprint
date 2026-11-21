package io.github.mjh5153.comply.runtime.api;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase.Login;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * The runtime connects as a LOGIN member of api_rw: not a superuser and not BYPASSRLS, so RLS applies. Flyway uses the
 * non-superuser migrator login that owns the tables. Never point the runtime at the container superuser: superusers
 * bypass row-level security even when it is forced, which would make every tenant test vacuous.
 */
final class ApiTestDatabase {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String TENANT_REF_KEY = "test-tenant-ref-key-0123456789abcdef0123456789";

    private ApiTestDatabase() {
    }

    static Map<String, Object> properties() {
        Login api = DB.loginAs("api_rw");
        Login migrator = DB.migrator();
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("COMPLY_DB_URL", api.url());
        props.put("COMPLY_DB_USER", api.username());
        props.put("COMPLY_DB_PASSWORD", api.password());
        props.put("COMPLY_MIGRATOR_USER", migrator.username());
        props.put("COMPLY_MIGRATOR_PASSWORD", migrator.password());
        props.put("COMPLY_TENANT_REF_KEY", TENANT_REF_KEY);
        return props;
    }

    static void register(DynamicPropertyRegistry registry) {
        properties().forEach((key, value) -> registry.add(key, () -> value));
    }
}
