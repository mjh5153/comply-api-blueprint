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
import java.util.TreeMap;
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
        Map<String, Boolean> nullable = nullableColumns();
        Set<String> tables = new TreeSet<>();
        for (Map<String, Object> c : classes()) {
            assertThat(tables.add((String) c.get("table"))).as("duplicate class table " + c.get("table")).isTrue();
            assertThat(c.keySet()).as((String) c.get("name")).containsExactlyInAnyOrderElementsOf(CLASS_KEYS);
            List<String> consumers = (List<String>) c.get("consumers");
            assertThat(consumers).as("consumers of " + c.get("name")).isNotEmpty();
            // Only the ID pattern is checked: comply-adapters has no helper that reads the spec requirement register.
            assertThat(consumers).as("consumer requirement IDs of " + c.get("name"))
                    .allSatisfy(consumer -> assertThat(consumer).containsPattern("\\b[A-Z]+-\\d+\\b"));
            String table = ((String) c.get("table")).replace("comply.", "");
            ((Map<String, Map<String, String>>) c.get("columns")).forEach((column, meta) -> {
                assertThat(meta.keySet()).as(table + "." + column).containsExactlyInAnyOrderElementsOf(COLUMN_KEYS);
                for (String key : COLUMN_KEYS) {
                    assertThat(meta.get(key)).as(table + "." + column + "." + key).isInstanceOf(String.class);
                    assertThat((String) meta.get(key)).as(table + "." + column + "." + key).isNotBlank();
                }
                String missing = meta.get("missing");
                if (Boolean.TRUE.equals(nullable.get(table + "." + column))) {
                    assertThat(missing).as(table + "." + column + " is nullable, so missing must say so")
                            .contains("store SQL NULL");
                } else {
                    assertThat(missing).as(table + "." + column + " is NOT NULL, so missing must reject")
                            .startsWith("reject");
                }
                registered.add(table + "." + column);
            });
        }
        assertThat(registered).isEqualTo(databaseColumns());
        assertDerivedClassesAreNeverSystemsOfRecord();
        assertClassificationVocabulary();
        assertLogAttributesWithinAllowList();
    }

    static Map<String, Boolean> nullableColumns() {
        Map<String, Boolean> result = new java.util.HashMap<>();
        DB.admin().sql("""
                select table_name || '.' || column_name || '=' || is_nullable from information_schema.columns
                where table_schema = 'comply' and table_name <> 'flyway_schema_history'""")
                .query(String.class).list().forEach(e -> {
                    int cut = e.lastIndexOf('=');
                    result.put(e.substring(0, cut), "YES".equals(e.substring(cut + 1)));
                });
        return result;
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
        assertThat(text).doesNotContainPattern("\\bP(T?\\d+[YMWDHS])+\\b")
                .doesNotContainPattern("(?i)\\b\\d+\\s*(h|hours?|d|days?|months?|years?)\\b");
    }

    @Test
    @Tag("DATA-30")
    @Tag("DATA-44")
    @Tag("DOM-05")
    @Tag("NG-11")
    void DATA30_DATA44_DOM05_NG11_analystLocationIsDeliberatelyNotCollected() {
        List<Map<String, Object>> decisions = (List<Map<String, Object>>) register.get("nonCollection");
        String locationLike = "(?i).*(\\blocation\\b|\\b(analyst|client|device|ip)[_ -]?(\\w+[_ -])?"
                + "(location|region|jurisdiction|geo\\w*)\\b|\\bgeo\\w*|\\blatitude\\b|\\blongitude\\b|\\bclient_ip\\b"
                + "|\\bip_addr\\w*).*";

        assertThat(decisions).anySatisfy(d -> {
            assertThat(d.get("datum")).isEqualTo("analyst_location");
            assertThat((String) d.get("decision")).isNotBlank();
            assertThat((List<String>) d.get("covers")).contains("analyst location", "inferred region",
                    "device location", "IP-derived jurisdiction");
        });
        assertThat(databaseColumns()).noneMatch(c -> c.split("\\.")[1].matches(locationLike));
        assertThat((List<String>) register.get("logAttributes")).noneMatch(a -> a.matches(locationLike));
    }

    private record IndexInfo(String table, boolean constraintBacked, List<String> keyColumns) {}

    @Test
    @Tag("DATA-41")
    void DATA41_everyIndexBeyondKeysAndEveryRegisteredAccessPathIsBackedByARealIndex() {
        Map<String, IndexInfo> indexes = new java.util.HashMap<>();
        DB.admin().sql("""
                select i.relname as index_name, t.relname as table_name,
                       exists (select 1 from pg_constraint c where c.conindid = x.indexrelid) as constraint_backed,
                       (select string_agg(a.attname, ',' order by k.ord)
                          from unnest(x.indkey::int2[]) with ordinality as k(attnum, ord)
                          join pg_attribute a on a.attrelid = x.indrelid and a.attnum = k.attnum
                         where k.ord <= x.indnkeyatts) as key_columns
                from pg_index x
                join pg_class i on i.oid = x.indexrelid
                join pg_class t on t.oid = x.indrelid
                join pg_namespace n on n.oid = i.relnamespace
                where n.nspname = 'comply' and t.relname <> 'flyway_schema_history'""")
                .query((rs, n) -> {
                    indexes.put(rs.getString("index_name"), new IndexInfo(rs.getString("table_name"),
                            rs.getBoolean("constraint_backed"), List.of(rs.getString("key_columns").split(","))));
                    return rs.getString("index_name");
                }).list();
        Set<String> extraIndexes = indexes.entrySet().stream().filter(e -> !e.getValue().constraintBacked())
                .map(Map.Entry::getKey).collect(Collectors.toCollection(TreeSet::new));
        List<Map<String, String>> registered = (List<Map<String, String>>) register.get("indexes");
        List<Map<String, Object>> accessPaths = (List<Map<String, Object>>) register.get("accessPaths");

        assertThat(extraIndexes).allSatisfy(ix -> assertThat(registered)
                .anySatisfy(r -> {
                    assertThat(r.get("name")).isEqualTo(ix);
                    assertThat(r.get("accessPath")).isNotBlank();
                }));
        // The register must not name indexes the schema lacks.
        assertThat(registered.stream().map(r -> r.get("name")).collect(Collectors.toSet()))
                .isSubsetOf(extraIndexes);

        assertThat(accessPaths).isNotEmpty();
        assertThat(accessPaths).anySatisfy(a -> assertThat(a.get("index")).isEqualTo("tenant_pkey"));
        assertThat(accessPaths).allSatisfy(a -> {
            assertThat(a.keySet()).containsExactlyInAnyOrder("name", "table", "predicate", "columns", "index",
                    "reader");
            assertThat((String) a.get("predicate")).isNotBlank();
            assertThat(indexes).as("access path " + a.get("name")).containsKey((String) a.get("index"));
            IndexInfo info = indexes.get((String) a.get("index"));
            assertThat(info.table()).as("table of " + a.get("index")).isEqualTo(a.get("table"));
            List<String> columns = (List<String>) a.get("columns");
            assertThat(columns).as("predicate columns of " + a.get("name")).isNotEmpty();
            assertThat(info.keyColumns()).as("predicate columns must lead index " + a.get("index"))
                    .startsWith(columns.toArray(new String[0]));
        });
    }

    /** Untagged guard: Task 8 carries the real DATA-24 verification. Called from the column test below. */
    private static void assertDerivedClassesAreNeverSystemsOfRecord() {
        List<Map<String, Object>> derivedCopies = (List<Map<String, Object>>) register.get("derivedCopies");

        assertThat(classes()).filteredOn(c -> Boolean.TRUE.equals(c.get("systemOfRecord")))
                .allSatisfy(c -> {
                    assertThat(c.get("classification")).as((String) c.get("name")).isNotEqualTo("derived");
                    assertThat(derivedCopies).noneSatisfy(d -> assertThat(d.get("name")).isEqualTo(c.get("name")));
                });

        assertThat(classes()).filteredOn(c -> "derived".equals(c.get("classification")))
                .allSatisfy(c -> {
                    assertThat(c.get("systemOfRecord")).isEqualTo(false);
                    assertThat(derivedCopies).anySatisfy(d -> assertThat(d.get("name")).isEqualTo(c.get("name")));
                });
        assertThat(derivedCopies).allSatisfy(d -> assertThat(d.keySet()).contains("name", "rebuildFrom", "purgeBy"));
        assertThat(derivedCopies).allSatisfy(d -> assertThat(d.get("registeredIn")).as((String) d.get("name"))
                .isIn("api", "worker", "ingestion", "platform"));
    }

    @Test
    @Tag("SEC-07")
    void SEC07_registerScopeMatchesTenantColumn() {
        Set<String> columns = databaseColumns();
        assertThat(classes()).allSatisfy(c -> {
            String table = ((String) c.get("table")).replace("comply.", "");
            boolean hasTenant = columns.contains(table + ".tenant_id");
            assertThat(c.get("scope")).as(table).isEqualTo(hasTenant ? "TENANT" : "SHARED_CATALOG");
        });
    }

    @Test
    @Tag("AC-03")
    void AC03_everyTableHasOneClassWithAPurposeConsumerOwnerAndRetentionPolicyAndNoClassNamesAMissingTable() {
        Set<String> databaseTables = new TreeSet<>(DB.admin().sql("""
                select table_name from information_schema.tables
                where table_schema = 'comply' and table_type = 'BASE TABLE' and table_name <> 'flyway_schema_history'""")
                .query(String.class).list());
        Map<String, Integer> classesPerTable = new TreeMap<>();
        for (Map<String, Object> c : classes()) {
            String name = (String) c.get("name");
            String table = ((String) c.get("table")).replace("comply.", "");
            classesPerTable.merge(table, 1, Integer::sum);
            assertThat(c.get("owner")).as("owner of " + name).isInstanceOf(String.class);
            assertThat((String) c.get("owner")).as("owner of " + name).isNotBlank();
            assertThat(c.get("dispositionPolicyId")).as("retention policy of " + name).isInstanceOf(String.class);
            assertThat((String) c.get("dispositionPolicyId")).as("retention policy of " + name).isNotBlank();
            assertThat((List<String>) c.get("consumers")).as("consumers of " + name).isNotEmpty();
            Map<String, Map<String, String>> columns = (Map<String, Map<String, String>>) c.get("columns");
            assertThat(columns).as("columns of " + name).isNotEmpty();
            columns.forEach((column, meta) -> assertThat(meta.get("purpose")).as(table + "." + column + " purpose")
                    .isNotBlank());
        }
        assertThat(classesPerTable.keySet()).as("tables with a class").isEqualTo(databaseTables);
        assertThat(classesPerTable).as("one class per table").allSatisfy((table, n) -> assertThat(n).isEqualTo(1));
    }

    /** Untagged helper, called from the DATA-01..03 test. */
    private static void assertClassificationVocabulary() {
        assertThat(classes()).allSatisfy(c -> assertThat(c.get("classification")).as((String) c.get("name"))
                .isIn("source", "asserted", "derived", "operational"));
    }

    /**
     * Untagged helper. The allow-list below is a test-local copy used only to check that the register's logAttributes
     * stay within the known vocabulary. The real log output is enforced against the register's logAttributes (parsed
     * from the YAML, not copied) by ObservabilityIT.DATA21_OBS03_logsUseOnlyAllowListedKeysAndCarryNoContentOrRawIdentifiers
     * in comply-api.
     */
    private static void assertLogAttributesWithinAllowList() {
        Set<String> allowed = new TreeSet<>(Set.of("@timestamp", "level", "logger_name", "message", "stack_trace",
                "service", "span_id", "http_method", "http_route", "http_status", "duration_ms", "error_type",
                "event", "request_key", "parser_id", "status", "failure_reason", "unit_count", "review_action", "draft_id",
                "subject_ref", "outcome", "reason", "boundary", "agent_run_id", "stage", "proposal_id", "input_hash",
                "output_hash", "input_tokens", "output_tokens", "rule_count", "active_tenant", "active_global",
                "published_count", "event_id", "thinking_tokens", "cost_micros", "policy_id", "record_count",
                "finding_code", "deletion_state", "step", "retries", "catalog_age_s", "billable_tokens", "over_budget",
                "drift", "sources", "stalest_age_seconds", "pool", "active", "max", "usage_pct", "model_kind"));
        Arrays.stream(CorrelationKey.values()).map(CorrelationKey::key).forEach(allowed::add);
        assertThat((List<String>) register.get("logAttributes")).isSubsetOf(allowed);
    }
}
