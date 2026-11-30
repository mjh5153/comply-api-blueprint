package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonExplanationCodec;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds.Published;
import io.github.mjh5153.comply.explanation.domain.ExplanationKey;
import io.github.mjh5153.comply.explanation.domain.ExplanationStatus;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.scan.application.PublishedPointerReconciler;
import io.github.mjh5153.comply.scan.application.PublishedPointerReconciler.Drift;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.EvidenceAssembler;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

/** The derived copies rebuild to what they were (AC-12, TEST-14) and the published pointer is checked (INV-13). */
@Implements({"AC-12", "TEST-14", "INV-13", "FR-14"})
class DerivedCopyRebuildIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    static final String PREDICATE = "{\"schemaVersion\":\"predicate/1\",\"root\":"
            + "{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}}";
    static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    final DataSource worker = DB.loginAs("worker_rw").dataSource();
    final DataSource api = DB.loginAs("api_rw").dataSource();
    final JdbcClient admin = DB.admin();

    /** The (rule_set_hash, bundle_hash) pairs of a catalog version's stored bundles, keyed by rule set hash. */
    Map<String, String> pairs(String catalog) {
        Map<String, String> pairs = new TreeMap<>();
        admin.sql("select rule_set_hash, bundle_hash from comply.evidence_bundle where catalog_version_id = :c")
                .param("c", catalog)
                .query((rs, n) -> pairs.put(rs.getString("rule_set_hash"), rs.getString("bundle_hash")))
                .list();
        return pairs;
    }

    @Test
    @Tag("AC-12")
    @Tag("TEST-14")
    void AC12_TEST14_bundleCacheRebuildsWithIdenticalHashes() {
        List<String> locators = List.of("nist:ac-1", "nist:ac-2");
        Published published = ScanSeeds.publishedRuleset(DB, List.of(PREDICATE, PREDICATE), locators);
        ScanSeeds.withUnits(DB, published, locators);
        JdbcPublishedRulesetReader reader = new JdbcPublishedRulesetReader(worker);
        JdbcEvidenceBundleStore store = new JdbcEvidenceBundleStore(worker, reader, CLOCK);
        EvidenceAssembler assembler = new EvidenceAssembler(reader, store, CLOCK);
        CatalogVersionId catalog = CatalogVersionId.of(published.catalogVersionId());
        List<PublishedRule> rules = reader.rules(RulesetVersionId.of(published.rulesetVersionId()));
        assertThat(rules).hasSize(2);
        List<List<PublishedRule>> ruleSets = List.of(rules, rules.subList(0, 1));

        List<EvidenceBundle> first = new ArrayList<>();
        for (List<PublishedRule> ruleSet : ruleSets) {
            first.add(assembler.assemble(catalog, ruleSet));
        }
        Map<String, String> recorded = pairs(catalog.value());
        assertThat(recorded).hasSize(2);

        store.invalidate(catalog.value());
        assertThat(pairs(catalog.value())).isEmpty();

        for (List<PublishedRule> ruleSet : ruleSets) {
            assembler.assemble(catalog, ruleSet);
        }
        assertThat(pairs(catalog.value())).isEqualTo(recorded);
        for (EvidenceBundle bundle : first) {
            assertThat(recorded).containsEntry(bundle.ruleSetHash().value(), bundle.bundleHash().value());
        }

        // Both hashes reproduce from the catalog's units, so a rebuild keeps both rows.
        store.rebuild(catalog.value());
        assertThat(pairs(catalog.value())).isEqualTo(recorded);
    }

    @Test
    @Tag("FR-14")
    void FR14_catalogPublishedAtIsTheCatalogVersionsPublicationTime() {
        Published published = ScanSeeds.publishedRuleset(DB, List.of(PREDICATE), List.of("nist:ac-1"));
        JdbcPublishedRulesetReader reader = new JdbcPublishedRulesetReader(worker);
        OffsetDateTime stored = admin.sql("select published_at from comply.catalog_version where catalog_version_id = :id")
                .param("id", published.catalogVersionId()).query(OffsetDateTime.class).single();
        assertThat(reader.catalogPublishedAt(CatalogVersionId.of(published.catalogVersionId())))
                .contains(stored.toInstant());
        assertThat(reader.catalogPublishedAt(CatalogVersionId.of("catalog_2001_01_01_1"))).isEmpty();
    }

    @Test
    @Tag("INV-13")
    void INV13_newPromptVersionInvalidatesExplanations() {
        TenantId tenant = new TenantId(UUID.randomUUID());
        DB.seedTenant(tenant, "ACTIVE");
        Published published = ScanSeeds.publishedRuleset(DB, List.of(PREDICATE), List.of("nist:ac-1"));
        UUID context = ScanSeeds.context(admin, tenant);
        UUID scope = ScanSeeds.scope(admin, tenant, context);
        UUID scan = ScanSeeds.scan(admin, tenant, context, scope, published);
        DataSource apiPool = DB.loginAs("api_rw").dataSource();
        JdbcExplanationStore store = new JdbcExplanationStore(
                new TenantScopedJdbc(apiPool, new DataSourceTransactionManager(apiPool)), apiPool,
                new JacksonExplanationCodec());
        ExplanationKey key = new ExplanationKey(scan, ContentHash.of("result".getBytes(StandardCharsets.UTF_8)),
                ContentHash.of("evidence".getBytes(StandardCharsets.UTF_8)), "scan-explanation.v1", "model-x");
        String body = "{\"items\":[{\"ruleId\":\"R-1\",\"summary\":\"R-1 applies.\",\"citedLocators\":[\"L-1\"]}]}";

        TenantContext.runAs(new AuthenticatedPrincipal(tenant, "sub-ref", Set.of()), () -> {
            UUID id = store.withUsageLock(java.time.YearMonth.from(NOW.atZone(ZoneOffset.UTC)), NOW,
                    java.time.Duration.ofMinutes(1), 0, 0, window -> window.reserve(key, NOW).orElseThrow());
            assertThat(store.finish(id, ExplanationStatus.SUCCEEDED, Optional.empty(), Optional.of(body),
                    new ModelResponse(body, 10, 5, 0), 12, 4, NOW.plusSeconds(1))).isTrue();

            assertThat(store.latestSucceeded(scan, "scan-explanation.v1", "model-x"))
                    .map(StoredExplanation::explanationId).contains(id);
            assertThat(store.latestSucceeded(scan, "scan-explanation.v2", "model-x")).isEmpty();
        });
        // The superseded row stays until the explanations step deletes it with its scan.
        assertThat(admin.sql("select count(*) from comply.scan_explanation where scan_id = :s and prompt_version = "
                + "'scan-explanation.v1'").param("s", scan).query(Long.class).single()).isEqualTo(1);
    }

    /** The audit event PublicationService writes for a publication; the scan seeds publish without one. */
    void auditPublication(Published published) {
        admin.sql("""
                insert into comply.catalog_audit_event (audit_id, actor_ref, action, target_type, target_ref,
                    target_version, outcome, occurred_at)
                values (:id, 'derived-copy-it', 'catalog.publish', 'catalog_version', :c, :r, 'SUCCEEDED',
                    clock_timestamp())""")
                .param("id", UUID.randomUUID()).param("c", published.catalogVersionId())
                .param("r", published.rulesetVersionId()).update();
    }

    @Test
    @Tag("INV-13")
    void INV13_currentPublishedReconciles() {
        Published older = ScanSeeds.publishedRuleset(DB, List.of(PREDICATE), List.of("nist:ac-1"));
        auditPublication(older);
        Published newer = ScanSeeds.publishedRuleset(DB, List.of(PREDICATE), List.of("nist:ac-1"));
        auditPublication(newer);
        PublishedPointerReconciler reconciler = new PublishedPointerReconciler(new JdbcPublicationLedger(api));

        assertThat(reconciler.check()).isEmpty();

        // As the migration owner, point the row back at the older version (the trigger wants version + 1).
        admin.sql("""
                update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                    version = version + 1""")
                .param("c", older.catalogVersionId()).param("r", older.rulesetVersionId()).update();
        Optional<Drift> drift = reconciler.check();
        assertThat(drift).isPresent();
        assertThat(drift.get().reason()).isEqualTo("pointer differs from the latest PUBLISHED status");
        assertThat(drift.get().actual()).contains(new PublishedPointer(
                CatalogVersionId.of(older.catalogVersionId()), RulesetVersionId.of(older.rulesetVersionId())));
        assertThat(drift.get().expected()).contains(new PublishedPointer(
                CatalogVersionId.of(newer.catalogVersionId()), RulesetVersionId.of(newer.rulesetVersionId())));

        admin.sql("""
                update comply.current_published set catalog_version_id = :c, ruleset_version_id = :r,
                    version = version + 1""")
                .param("c", newer.catalogVersionId()).param("r", newer.rulesetVersionId()).update();
        assertThat(reconciler.check()).isEmpty();
    }
}
