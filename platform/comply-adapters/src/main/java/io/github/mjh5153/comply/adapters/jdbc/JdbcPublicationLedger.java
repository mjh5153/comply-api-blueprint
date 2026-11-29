package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.port.PublicationLedger;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import java.util.Objects;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Read-only view of the publication record on whichever pool the caller supplies (INV-13, AC-12). */
@Implements({"INV-13", "AC-12"})
public final class JdbcPublicationLedger implements PublicationLedger {
    private final JdbcClient jdbc;

    public JdbcPublicationLedger(DataSource dataSource) {
        this.jdbc = JdbcClient.create(Objects.requireNonNull(dataSource, "dataSource"));
    }

    @Override
    public Optional<PublishedPointer> pointer() {
        return jdbc.sql("""
                select catalog_version_id, ruleset_version_id from comply.current_published
                where singleton and catalog_version_id is not null""")
                .query((rs, n) -> pointer(rs.getString("catalog_version_id"), rs.getString("ruleset_version_id")))
                .optional();
    }

    @Override
    public Optional<PublishedPointer> latestPublishedStatus() {
        return jdbc.sql("""
                select s.catalog_version_id, r.ruleset_version_id
                from comply.catalog_version_status s
                join comply.ruleset_version r on r.catalog_version_id = s.catalog_version_id
                where s.status = 'PUBLISHED'
                order by s.recorded_at desc, s.catalog_version_id desc
                limit 1""")
                .query((rs, n) -> pointer(rs.getString("catalog_version_id"), rs.getString("ruleset_version_id")))
                .optional();
    }

    /** The audit row's target_ref is the catalog version and target_version the ruleset, with the status row as fallback. */
    @Override
    public Optional<PublishedPointer> latestPublishAudit() {
        return jdbc.sql("""
                select a.target_ref as catalog_version_id,
                       coalesce(a.target_version, r.ruleset_version_id) as ruleset_version_id
                from comply.catalog_audit_event a
                left join comply.ruleset_version r on r.catalog_version_id = a.target_ref
                where a.action = 'catalog.publish' and a.outcome = 'SUCCEEDED'
                order by a.occurred_at desc, a.audit_id desc
                limit 1""")
                .query((rs, n) -> pointer(rs.getString("catalog_version_id"), rs.getString("ruleset_version_id")))
                .optional();
    }

    private static PublishedPointer pointer(String catalog, String ruleset) {
        return new PublishedPointer(CatalogVersionId.of(catalog), RulesetVersionId.of(ruleset));
    }
}
