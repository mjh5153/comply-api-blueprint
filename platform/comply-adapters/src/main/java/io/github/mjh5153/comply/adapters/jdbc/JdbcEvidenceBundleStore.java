package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The shared evidence bundle table on the worker pool, with no tenant binding: a bundle holds catalog clause bodies
 * only. As a derived copy it is rebuilt from the catalog's normalized units and has nothing to purge per tenant.
 */
@Implements({"NFR-07", "ARCH-20", "ING-20"})
public final class JdbcEvidenceBundleStore implements EvidenceBundleStore, DerivedCopy {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcClient jdbc;
    private final PublishedRulesetReader reader;

    public JdbcEvidenceBundleStore(DataSource workerPool, PublishedRulesetReader reader, Clock clock) {
        this.jdbc = JdbcClient.create(Objects.requireNonNull(workerPool, "workerPool"));
        this.reader = Objects.requireNonNull(reader, "reader");
        Objects.requireNonNull(clock, "clock");
    }

    @Override
    public String name() {
        return "evidence_bundle";
    }

    @Override
    public Optional<EvidenceBundle> find(CatalogVersionId catalog, ContentHash ruleSetHash) {
        return load(catalog.value(), ruleSetHash.value());
    }

    /**
     * One query: the row joined to its bodies as Postgres renders them. Each body comes back through jsonb exactly as
     * it left the normalized unit table, so the bundle hash of a stored bundle can be recomputed byte for byte.
     */
    private Optional<EvidenceBundle> load(String catalog, String ruleSetHash) {
        String[] bundleHash = new String[1];
        Instant[] createdAt = new Instant[1];
        SortedMap<String, String> bodies = new TreeMap<>();
        boolean[] found = new boolean[1];
        jdbc.sql("""
                select b.bundle_hash, b.created_at, e.key as locator, e.value::text as body
                from comply.evidence_bundle b
                left join lateral jsonb_each(b.body -> 'bodies') e on true
                where b.catalog_version_id = :c and b.rule_set_hash = :h""")
                .param("c", catalog).param("h", ruleSetHash)
                .query((RowCallbackHandler) rs -> {
                    found[0] = true;
                    bundleHash[0] = rs.getString("bundle_hash");
                    createdAt[0] = rs.getObject("created_at", OffsetDateTime.class).toInstant();
                    String locator = rs.getString("locator");
                    if (locator != null) {
                        bodies.put(locator, rs.getString("body"));
                    }
                });
        if (!found[0]) {
            return Optional.empty();
        }
        return Optional.of(new EvidenceBundle(CatalogVersionId.of(catalog), ContentHash.parse(ruleSetHash),
                ContentHash.parse(bundleHash[0]), bodies, createdAt[0]));
    }

    @Override
    public void put(EvidenceBundle bundle) {
        jdbc.sql("""
                insert into comply.evidence_bundle (catalog_version_id, rule_set_hash, bundle_hash, body, created_at)
                values (:c, :h, :b, cast(:body as jsonb), :at)
                on conflict (catalog_version_id, rule_set_hash) do nothing""")
                .param("c", bundle.catalog().value())
                .param("h", bundle.ruleSetHash().value())
                .param("b", bundle.bundleHash().value())
                .param("body", bodyJson(bundle.bodies()))
                .param("at", OffsetDateTime.ofInstant(bundle.createdAt(), ZoneOffset.UTC))
                .update();
    }

    /**
     * The bodies are embedded verbatim, never re-parsed: the bundle hash covers this exact text, and a parse would
     * change decimals such as 1.50 or 0.12345678901234567890. Each body is jsonb text from the catalog; Postgres
     * rejects anything that is not JSON when the column is cast.
     */
    private static String bodyJson(Map<String, String> bodies) {
        StringBuilder json = new StringBuilder("{\"bodies\":{");
        boolean first = true;
        for (Map.Entry<String, String> unit : bodies.entrySet()) {
            if (!first) {
                json.append(',');
            }
            first = false;
            try {
                json.append(JSON.writeValueAsString(unit.getKey()));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("evidence locator cannot be quoted", e);
            }
            json.append(':').append(unit.getValue());
        }
        return json.append("}}").toString();
    }

    @Override
    public void invalidate(String key) {
        jdbc.sql("delete from comply.evidence_bundle where catalog_version_id = :c").param("c", key).update();
    }

    /** Re-reads every stored bundle of the catalog version and deletes one whose hash no longer reproduces. */
    @Override
    public void rebuild(String fromVersion) {
        CatalogVersionId catalog = CatalogVersionId.of(fromVersion);
        List<String> ruleSetHashes = jdbc.sql("select rule_set_hash from comply.evidence_bundle "
                + "where catalog_version_id = :c order by rule_set_hash").param("c", catalog.value())
                .query(String.class).list();
        for (String ruleSetHash : ruleSetHashes) {
            Optional<EvidenceBundle> stored = load(catalog.value(), ruleSetHash);
            if (stored.isEmpty() || !reproduces(catalog, stored.get())) {
                jdbc.sql("delete from comply.evidence_bundle where catalog_version_id = :c and rule_set_hash = :h")
                        .param("c", catalog.value()).param("h", ruleSetHash).update();
            }
        }
    }

    private boolean reproduces(CatalogVersionId catalog, EvidenceBundle stored) {
        Map<String, String> current = reader.unitBodies(catalog, stored.bodies().keySet());
        SortedMap<String, String> bodies = new TreeMap<>();
        for (String locator : stored.bodies().keySet()) {
            String body = current.get(locator);
            if (body == null) {
                return false;
            }
            bodies.put(locator, body);
        }
        return EvidenceBundle.bundleHashOf(catalog, bodies).equals(stored.bundleHash());
    }

    /** A bundle holds no tenant data (decision 16), so there is nothing to delete for a tenant. */
    @Override
    public void purge(TenantId tenantId) {
        // Intentionally empty.
    }
}
