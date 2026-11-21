package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.lifecycle.domain.DispositionPolicyId;
import io.github.mjh5153.comply.shared.domain.CorrelationKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

@SuppressWarnings("unchecked")
class PurposeRegisterIT {

    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    /** Failsafe runs with the module directory as working directory. */
    static final Path REGISTER = Path.of("..", "data-dictionary", "purpose-register.yaml");
    static final Set<String> CLASS_KEYS = Set.of("name", "table", "consumers", "owner", "systemOfRecord",
            "classification", "scope", "sensitivity", "timeSemantics", "lineage", "dispositionPolicyId", "columns");
    static final Set<String> COLUMN_KEYS = Set.of("purpose", "missing", "unknown", "notApplicable", "stale");

    static String text;
    static Map<String, Object> register;

    @BeforeAll
    static void load() throws Exception {
        text = Files.readString(REGISTER);
        register = new Yaml().load(text);
    }

    static List<Map<String, Object>> classes() {
        return (List<Map<String, Object>>) register.get("classes");
    }

    static Set<String> databaseColumns() {
        return new TreeSet<>(DB.admin().sql("""
                select table_name || '.' || column_name from information_schema.columns
                where table_schema = 'comply' and table_name <> 'flyway_schema_history'""")
                .query(String.class).list());
    }

    @Test
    @Tag("DATA-01")
    @Tag("DATA-02")
    @Tag("DATA-03")
    void DATA01_DATA02_DATA03_everyMigratedColumnHasARegisteredPurposeAndEveryClassHasAConsumer() {
        Set<String> registered = new TreeSet<>();
        for (Map<String, Object> c : classes()) {
            assertThat(c.keySet()).as((String) c.get("name")).containsExactlyInAnyOrderElementsOf(CLASS_KEYS);
            assertThat((List<String>) c.get("consumers")).as("consumers of " + c.get("name")).isNotEmpty();
            String table = ((String) c.get("table")).replace("comply.", "");
            ((Map<String, Map<String, String>>) c.get("columns")).forEach((column, meta) -> {
                assertThat(meta.keySet()).as(table + "." + column).containsExactlyInAnyOrderElementsOf(COLUMN_KEYS);
                assertThat(meta.get("purpose")).as(table + "." + column).isNotBlank();
                registered.add(table + "." + column);
            });
        }
        assertThat(registered).isEqualTo(databaseColumns());
    }

    @Test
    @Tag("DATA-05")
    void DATA05_governanceMetadataLivesInTheRegisterNotOnRows() {
        assertThat(databaseColumns()).noneMatch(c -> c.split("\\.")[1].matches(
                "(?i).*(owner|classification|sensitivity|retention|retain_until|disposition|lineage|purpose|legal_basis).*"));
    }

    @Test
    @Tag("DATA-27")
    void DATA27_classesUseKnownDispositionPolicyIdsAndTheRegisterHoldsNoDurations() {
        Set<String> known = Arrays.stream(DispositionPolicyId.values()).map(DispositionPolicyId::id)
                .collect(Collectors.toSet());

        assertThat(classes()).allSatisfy(c -> assertThat(known).contains((String) c.get("dispositionPolicyId")));
        assertThat(text).doesNotContainPattern("(?i)\\b\\d+\\s*(days?|weeks?|months?|years?)\\b")
                .doesNotContainPattern("\\bP\\d+[DWMY]\\b");
    }

    @Test
    @Tag("DATA-30")
    @Tag("DATA-44")
    @Tag("DOM-05")
    @Tag("NG-11")
    void DATA30_DATA44_DOM05_NG11_analystLocationIsDeliberatelyNotCollected() {
        List<Map<String, Object>> decisions = (List<Map<String, Object>>) register.get("nonCollection");
        String locationLike = "(?i).*(location|geo|region|country|ip_addr|client_ip|jurisdiction|latitude|longitude).*";

        assertThat(decisions).anySatisfy(d -> assertThat(d.get("datum")).isEqualTo("analyst_location"));
        assertThat(databaseColumns()).noneMatch(c -> c.split("\\.")[1].matches(locationLike));
        assertThat((List<String>) register.get("logAttributes")).noneMatch(a -> a.matches(locationLike));
    }

    @Test
    @Tag("DATA-41")
    void DATA41_everyIndexBeyondKeysServesARegisteredAccessPath() {
        List<String> extraIndexes = DB.admin().sql("""
                select i.relname from pg_index x
                join pg_class i on i.oid = x.indexrelid
                join pg_class t on t.oid = x.indrelid
                join pg_namespace n on n.oid = i.relnamespace
                where n.nspname = 'comply'
                  and t.relname <> 'flyway_schema_history'
                  and not exists (select 1 from pg_constraint c where c.conindid = x.indexrelid)""")
                .query(String.class).list();
        List<Map<String, String>> registered = (List<Map<String, String>>) register.get("indexes");

        assertThat(extraIndexes).allSatisfy(ix -> assertThat(registered)
                .anySatisfy(r -> {
                    assertThat(r.get("name")).isEqualTo(ix);
                    assertThat(r.get("accessPath")).isNotBlank();
                }));
        // The register must not name indexes the schema lacks.
        assertThat(registered.stream().map(r -> r.get("name")).collect(Collectors.toSet()))
                .isSubsetOf(extraIndexes);
    }

    @Test
    @Tag("DATA-24")
    void DATA24_derivedClassesAreNeverSystemsOfRecordAndAreRegisteredAsRebuildable() {
        List<Map<String, Object>> derivedCopies = (List<Map<String, Object>>) register.get("derivedCopies");

        assertThat(classes()).filteredOn(c -> "derived".equals(c.get("classification")))
                .allSatisfy(c -> {
                    assertThat(c.get("systemOfRecord")).isEqualTo(false);
                    assertThat(derivedCopies).anySatisfy(d -> assertThat(d.get("name")).isEqualTo(c.get("name")));
                });
        assertThat(derivedCopies).allSatisfy(d -> assertThat(d.keySet()).contains("name", "rebuildFrom", "purgeBy"));
    }

    @Test
    @Tag("DATA-21")
    void DATA21_scopeMatchesTenantColumnAndLogAttributesAreReferencesOnly() {
        Set<String> columns = databaseColumns();
        assertThat(classes()).allSatisfy(c -> {
            String table = ((String) c.get("table")).replace("comply.", "");
            boolean hasTenant = columns.contains(table + ".tenant_id");
            assertThat(c.get("scope")).as(table).isEqualTo(hasTenant ? "TENANT" : "SHARED_CATALOG");
            assertThat(c.get("classification")).isIn("source", "asserted", "derived", "operational");
        });
        Set<String> allowed = new TreeSet<>(Set.of("@timestamp", "level", "logger_name", "message", "stack_trace",
                "service", "span_id", "http_method", "http_route", "http_status", "duration_ms", "error_type",
                "event"));
        Arrays.stream(CorrelationKey.values()).map(CorrelationKey::key).forEach(allowed::add);
        assertThat((List<String>) register.get("logAttributes")).isSubsetOf(allowed);
    }
}
