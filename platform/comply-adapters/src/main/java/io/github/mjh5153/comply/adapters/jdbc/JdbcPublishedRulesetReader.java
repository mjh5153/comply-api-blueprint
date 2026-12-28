package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonStageCodec;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.review.domain.CopyRun;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reads the shared published catalog: the pointer, the ruleset, fact definitions and unit bodies (no tenant data). */
@Implements({"SCAN-15", "DATA-12", "AGT-14", "FR-14", "RKG-12"})
public final class JdbcPublishedRulesetReader implements PublishedRulesetReader {
    private static final int LOCATOR_CHUNK = 500;

    private final JdbcClient jdbc;
    private final JacksonStageCodec codec = new JacksonStageCodec();

    public JdbcPublishedRulesetReader(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public Optional<PublishedPointer> current() {
        return jdbc.sql("""
                select catalog_version_id, ruleset_version_id from comply.current_published
                where singleton and catalog_version_id is not null""")
                .query((rs, row) -> new PublishedPointer(CatalogVersionId.of(rs.getString("catalog_version_id")),
                        RulesetVersionId.of(rs.getString("ruleset_version_id"))))
                .optional();
    }

    @Override
    public List<PublishedRule> rules(RulesetVersionId ruleset) {
        List<PublishedRule> rules = new ArrayList<>();
        jdbc.sql("""
                select rule_id, unit_locator, predicate::text as predicate_json, predicate_hash, supporting_locators
                from comply.catalog_rule where ruleset_version_id = :id order by rule_id""")
                .param("id", ruleset.value())
                .query((RowCallbackHandler) rs -> rules.add(rule(rs.getObject("rule_id", UUID.class),
                        rs.getString("unit_locator"), rs.getString("predicate_json"), rs.getString("predicate_hash"),
                        rs.getArray("supporting_locators"))));
        return List.copyOf(rules);
    }

    private PublishedRule rule(UUID id, String locator, String predicateJson, String hash, java.sql.Array supporting)
            throws SQLException {
        try {
            String[] locators = (String[]) supporting.getArray();
            return new PublishedRule(id, locator, codec.decodePredicate(predicateJson), ContentHash.parse(hash),
                    Arrays.asList(locators));
        } catch (FailClosed | IllegalArgumentException e) {
            // A published predicate that no longer decodes is a worker failure, never a tenant message.
            throw new ScanException(ScanError.SCAN_RULE_INVALID);
        }
    }

    @Override
    public Map<String, FactDefinition> facts() {
        return JdbcFactCatalog.load(jdbc);
    }

    @Override
    public Set<String> provisionalFacts() {
        return Set.copyOf(jdbc.sql("""
                select fact_id from (
                    select distinct on (fact_id) fact_id, status from comply.fact_definition
                    order by fact_id, version desc) latest
                where status = 'PROVISIONAL'""")
                .query(String.class)
                .list());
    }

    @Override
    public Map<String, String> unitBodies(CatalogVersionId catalog, Collection<String> locators) {
        Map<String, String> bodies = new TreeMap<>();
        List<String> wanted = new ArrayList<>(new TreeSet<>(locators));
        for (int from = 0; from < wanted.size(); from += LOCATOR_CHUNK) {
            List<String> chunk = wanted.subList(from, Math.min(wanted.size(), from + LOCATOR_CHUNK));
            // The crawler unit first (RKG-0b): a catalog published before RKG-0b can hold a stale copy.
            jdbc.sql("""
                    select u.locator, u.body::text as body from comply.normalized_unit u
                    join comply.catalog_version_member m on m.run_id = u.run_id
                    join comply.normalization_run r on r.run_id = u.run_id
                    where m.catalog_version_id = :catalog and u.locator in (:locators)
                    order by u.locator, r.request_key = any(:copyKeys), u.run_id""")
                    .param("catalog", catalog.value())
                    .param("locators", chunk)
                    .param("copyKeys", CopyRun.REQUEST_KEYS.toArray(String[]::new))
                    .query((RowCallbackHandler) rs -> bodies.putIfAbsent(rs.getString("locator"), rs.getString("body")));
        }
        return new LinkedHashMap<>(bodies);
    }

    @Override
    public boolean catalogExists(CatalogVersionId catalog) {
        return jdbc.sql("select exists (select 1 from comply.catalog_version where catalog_version_id = :id)")
                .param("id", catalog.value())
                .query(Boolean.class)
                .single();
    }

    @Override
    public Optional<Instant> catalogPublishedAt(CatalogVersionId catalog) {
        return jdbc.sql("select published_at from comply.catalog_version where catalog_version_id = :id")
                .param("id", catalog.value())
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }
}
