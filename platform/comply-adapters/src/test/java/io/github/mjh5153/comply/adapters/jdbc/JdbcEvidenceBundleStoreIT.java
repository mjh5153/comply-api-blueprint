package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The shared evidence bundle table, on the worker pool. Each test publishes its own catalog version. */
@Implements({"NFR-07", "ARCH-20", "ING-20", "DATA-24"})
class JdbcEvidenceBundleStoreIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final ObjectMapper JSON = new ObjectMapper();
    static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final Set<String> TENANT_KEYS = Set.of("tenantId", "tenant_id", "tenantRef", "subject", "factId",
            "scope", "context", "prompt", "result");

    final DataSource worker = DB.loginAs("worker_rw").dataSource();
    final JdbcClient admin = DB.admin();
    final StubReader reader = new StubReader();
    final JdbcEvidenceBundleStore store = new JdbcEvidenceBundleStore(worker, reader, CLOCK);

    /** A fresh published catalog version; the table's foreign key needs a real one. */
    static String catalog() {
        return ScanSeeds.publishedRuleset(DB, List.of("{\"schemaVersion\":\"predicate/1\",\"root\":"
                + "{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}}"),
                List.of("nist:ac-1")).catalogVersionId();
    }

    static SortedMap<String, String> bodies(String... locators) {
        SortedMap<String, String> bodies = new TreeMap<>();
        for (String locator : locators) {
            bodies.put(locator, "{\"clause\": \"text of " + locator + "\"}");
        }
        return bodies;
    }

    static EvidenceBundle bundle(String catalog, List<UUID> ruleIds, SortedMap<String, String> bodies) {
        return EvidenceBundle.of(CatalogVersionId.of(catalog), ruleIds, bodies, NOW);
    }

    static TenantId tenantWithSentinels(JdbcClient admin, String sentinel) {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        UUID context = ScanSeeds.context(admin, tenant);
        admin.sql("""
                insert into comply.fact_assertion (tenant_id, context_version_id, ordinal, fact_id, fact_version,
                    subject, value_state, value, source, method, observed_at, received_at, verification, late)
                values (:t, :c, 0, 'hipaa.entity_type', 1, :subject, 'KNOWN', to_jsonb(cast(:v as text)),
                    'ORGANIZATION', 'DECLARED', now(), now(), 'UNVERIFIED', false)""")
                .param("t", tenant.value()).param("c", context).param("subject", "system:" + sentinel.toLowerCase(java.util.Locale.ROOT))
                .param("v", "VALUE-" + sentinel).update();
        return tenant;
    }

    long rows(String catalog) {
        return admin.sql("select count(*) from comply.evidence_bundle where catalog_version_id = :c")
                .param("c", catalog).query(Long.class).single();
    }

    static void keysOf(JsonNode node, Set<String> into) {
        if (node.isObject()) {
            node.fields().forEachRemaining(e -> {
                into.add(e.getKey());
                keysOf(e.getValue(), into);
            });
        } else if (node.isArray()) {
            node.forEach(child -> keysOf(child, into));
        }
    }

    @Test
    @Tag("NFR-07")
    @Tag("ARCH-20")
    void NFR07_ARCH20_bundlesHoldNoTenantDataAndPurgeDeletesNothing() throws Exception {
        String catalog = catalog();
        String sentinelA = "SENTINELA" + UUID.randomUUID().toString().replace("-", "");
        String sentinelB = "SENTINELB" + UUID.randomUUID().toString().replace("-", "");
        TenantId a = tenantWithSentinels(admin, sentinelA);
        tenantWithSentinels(admin, sentinelB);
        EvidenceBundle bundle = bundle(catalog, List.of(UUID.randomUUID(), UUID.randomUUID()),
                bodies("hipaa:164.103", "hipaa:164.104", "nist:ac-1"));

        store.put(bundle);
        store.put(bundle);

        assertThat(rows(catalog)).isEqualTo(1);
        assertThat(admin.sql("select string_agg(column_name, ',' order by column_name) from "
                + "information_schema.columns where table_schema = 'comply' and table_name = 'evidence_bundle'")
                .query(String.class).single())
                .isEqualTo("body,bundle_hash,catalog_version_id,created_at,rule_set_hash");

        String bodyText = admin.sql("select body::text from comply.evidence_bundle where catalog_version_id = :c")
                .param("c", catalog).query(String.class).single();
        JsonNode body = JSON.readTree(bodyText);
        Set<String> keys = new HashSet<>();
        keysOf(body, keys);
        assertThat(keys).containsExactlyInAnyOrder("bodies", "hipaa:164.103", "hipaa:164.104", "nist:ac-1",
                "clause");
        assertThat(keys).doesNotContainAnyElementsOf(TENANT_KEYS);
        assertThat(body.fieldNames()).toIterable().containsExactly("bodies");
        assertThat(bodyText).doesNotContain(sentinelA).doesNotContain(sentinelB)
                .doesNotContain(sentinelA.toLowerCase(java.util.Locale.ROOT))
                .doesNotContain(sentinelB.toLowerCase(java.util.Locale.ROOT));
        // The sentinels are in the tenants' own rows, so the check above would fail if a copy leaked in.
        assertThat(admin.sql("select count(*) from comply.fact_assertion where subject like :s")
                .param("s", "%" + sentinelA.toLowerCase(java.util.Locale.ROOT)).query(Long.class).single()).isEqualTo(1);

        // A stored bundle reads back with the bodies exactly as the catalog renders them (jsonb text).
        EvidenceBundle read = store.find(bundle.catalog(), bundle.ruleSetHash()).orElseThrow();
        assertThat(read.bundleHash()).isEqualTo(bundle.bundleHash());
        assertThat(read.bodies().keySet()).containsExactly("hipaa:164.103", "hipaa:164.104", "nist:ac-1");
        assertThat(read.createdAt()).isEqualTo(NOW);
        assertThat(EvidenceBundle.bundleHashOf(read.catalog(), read.bodies())).isEqualTo(read.bundleHash());

        store.purge(a);
        assertThat(rows(catalog)).isEqualTo(1);
        assertThat(store.name()).isEqualTo("evidence_bundle");

        store.invalidate(catalog);
        assertThat(rows(catalog)).isZero();
        assertThat(store.find(bundle.catalog(), bundle.ruleSetHash())).isEmpty();

        // The API pool reads bundles but never writes them.
        store.put(bundle);
        JdbcClient api = JdbcClient.create(DB.loginAs("api_rw").dataSource());
        assertThat(api.sql("select count(*) from comply.evidence_bundle where catalog_version_id = :c")
                .param("c", catalog).query(Long.class).single()).isEqualTo(1);
        assertThatThrownBy(() -> api.sql("""
                insert into comply.evidence_bundle (catalog_version_id, rule_set_hash, bundle_hash, body, created_at)
                values (:c, :h, :b, '{"bodies":{}}'::jsonb, now())""")
                .param("c", catalog).param("h", ContentHash.of(new byte[] {1}).value())
                .param("b", ContentHash.of(new byte[] {2}).value()).update())
                .rootCause().isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).isEqualTo("42501"));
    }

    @Test
    @Tag("DATA-24")
    @Tag("ING-20")
    void DATA24_ING20_rebuildKeepsABundleThatReproducesAndDeletesOneThatDoesNot() {
        String catalog = catalog();
        EvidenceBundle same = bundle(catalog, List.of(UUID.randomUUID()), bodies("nist:ac-1", "nist:ac-2"));
        EvidenceBundle edited = bundle(catalog, List.of(UUID.randomUUID()), bodies("nist:ac-3"));
        EvidenceBundle gone = bundle(catalog, List.of(UUID.randomUUID()), bodies("nist:ac-4"));
        EvidenceBundle other = bundle(catalog(), List.of(UUID.randomUUID()), bodies("nist:ac-9"));
        // Single-key bodies render the same text in jsonb as they were written, so the stored hashes reproduce.
        for (EvidenceBundle b : List.of(same, edited, gone, other)) {
            store.put(b);
            b.bodies().forEach(reader.bodies::put);
        }
        reader.bodies.put("nist:ac-3", "{\"clause\": \"edited\"}");
        reader.bodies.remove("nist:ac-4");

        store.rebuild(catalog);

        assertThat(store.find(same.catalog(), same.ruleSetHash())).isPresent();
        assertThat(store.find(edited.catalog(), edited.ruleSetHash())).isEmpty();
        assertThat(store.find(gone.catalog(), gone.ruleSetHash())).isEmpty();
        assertThat(store.find(other.catalog(), other.ruleSetHash())).isPresent();
        assertThat(rows(catalog)).isEqualTo(1);
    }

    @Test
    @Tag("DATA-22")
    @Tag("ING-20")
    void DATA22_ING20_aStoredBundleReturnsTheBodiesItWasHashedOver() {
        String catalog = catalog();
        String[] sources = {
            "{\"clause\": \"c\", \"a\": {\"deep\": [1, 2.50, {\"z\": null}], \"b\": true}, \"longerkey\": 1.50}",
            "{\"amount\": 0.12345678901234567890, \"id\": 12345678901234567890123, \"list\": [1.0, 1e3, \"x\"]}"};
        SortedMap<String, String> bodies = new TreeMap<>();
        for (int i = 0; i < sources.length; i++) {
            // What unitBodies returns: the text Postgres renders for the jsonb column.
            bodies.put("nist:ac-" + i, admin.sql("select cast(:b as jsonb)::text").param("b", sources[i])
                    .query(String.class).single());
        }
        assertThat(bodies.get("nist:ac-0")).contains("1.50").contains("2.50");
        assertThat(bodies.get("nist:ac-1")).contains("0.12345678901234567890");
        EvidenceBundle bundle = bundle(catalog, List.of(UUID.randomUUID()), bodies);

        store.put(bundle);
        EvidenceBundle read = store.find(bundle.catalog(), bundle.ruleSetHash()).orElseThrow();

        assertThat(read.bodies()).isEqualTo(bundle.bodies());
        assertThat(EvidenceBundle.bundleHashOf(read.catalog(), read.bodies())).isEqualTo(read.bundleHash())
                .isEqualTo(bundle.bundleHash());
        reader.bodies.putAll(bodies);
        store.rebuild(catalog);
        assertThat(store.find(bundle.catalog(), bundle.ruleSetHash())).isPresent();
    }

    @Test
    @Tag("DATA-24")
    void DATA24_theScanAdaptersFactoryRegistersTheStoreOnlyWhenARegistryExists() {
        DerivedCopyRegistry registry = new DerivedCopyRegistry();

        JdbcEvidenceBundleStore registered = ScanAdapters.evidenceBundleStore(worker, CLOCK, Optional.of(registry));
        ScanAdapters.evidenceBundleStore(worker, CLOCK, Optional.empty());

        assertThat(registry.all()).containsExactly(registered);
    }

    /** Renders whatever bodies the test sets; the store only calls unitBodies. */
    static final class StubReader implements PublishedRulesetReader {
        final Map<String, String> bodies = new TreeMap<>();

        @Override
        public Map<String, String> unitBodies(CatalogVersionId catalog, Collection<String> locators) {
            Map<String, String> found = new TreeMap<>();
            for (String locator : new ArrayList<>(locators)) {
                if (bodies.containsKey(locator)) {
                    found.put(locator, bodies.get(locator));
                }
            }
            return found;
        }

        @Override
        public Optional<PublishedPointer> current() {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<PublishedRule> rules(RulesetVersionId ruleset) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, FactDefinition> facts() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Set<String> provisionalFacts() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean catalogExists(CatalogVersionId catalog) {
            throw new UnsupportedOperationException();
        }
    }
}
