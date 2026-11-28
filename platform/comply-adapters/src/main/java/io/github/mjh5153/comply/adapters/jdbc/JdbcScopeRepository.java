package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.ScopeItem;
import io.github.mjh5153.comply.scan.domain.ScopeKind;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Assessment scope versions with their regulation prefixes and items, under the tenant's RLS (DATA-13). */
@Implements({"DOM-02", "DATA-13", "CTX-03", "SEC-03", "SEC-08"})
public final class JdbcScopeRepository implements ScopeRepository {
    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public JdbcScopeRepository(TenantScopedJdbc scoped, DataSource dataSource) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public void insert(AssessmentScopeVersion version) {
        TenantGuard.requireSameTenant(version.tenantId());
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, version.tenantId());
            jdbc.sql("""
                    insert into comply.assessment_scope_version
                        (tenant_id, scope_version_id, context_version_id, supersedes, content_hash, created_at)
                    values (:tenant, :id, :context, :supersedes, :hash, :created)""")
                    .param("tenant", version.tenantId().value())
                    .param("id", version.scopeVersionId())
                    .param("context", version.contextVersionId())
                    .param("supersedes", version.supersedes(), Types.OTHER)
                    .param("hash", version.contentHash().value())
                    .param("created", version.createdAt().atOffset(ZoneOffset.UTC))
                    .update();
            for (String prefix : version.includedPrefixes()) {
                insertPrefix(version, prefix, true);
            }
            for (String prefix : version.excludedPrefixes()) {
                insertPrefix(version, prefix, false);
            }
            List<ScopeItem> items = version.items();
            for (int ordinal = 0; ordinal < items.size(); ordinal++) {
                ScopeItem item = items.get(ordinal);
                jdbc.sql("""
                        insert into comply.scope_item (tenant_id, scope_version_id, ordinal, kind, ref, included, reason)
                        values (:tenant, :id, :ordinal, :kind, :ref, :included, :reason)""")
                        .param("tenant", version.tenantId().value())
                        .param("id", version.scopeVersionId())
                        .param("ordinal", ordinal)
                        .param("kind", item.kind().name())
                        .param("ref", item.ref())
                        .param("included", item.included())
                        .param("reason", item.reason())
                        .update();
            }
            return null;
        });
    }

    private void insertPrefix(AssessmentScopeVersion version, String prefix, boolean included) {
        jdbc.sql("""
                insert into comply.scope_regulation (tenant_id, scope_version_id, prefix, included)
                values (:tenant, :id, :prefix, :included)""")
                .param("tenant", version.tenantId().value())
                .param("id", version.scopeVersionId())
                .param("prefix", prefix)
                .param("included", included)
                .update();
    }

    @Override
    public Optional<AssessmentScopeVersion> find(UUID scopeVersionId) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            Optional<Header> header = jdbc.sql("""
                    select context_version_id, supersedes, content_hash, created_at
                    from comply.assessment_scope_version where tenant_id = :tenant and scope_version_id = :id""")
                    .param("tenant", tenant.value())
                    .param("id", scopeVersionId)
                    .query((rs, row) -> new Header(rs.getObject("context_version_id", UUID.class),
                            rs.getObject("supersedes", UUID.class), ContentHash.parse(rs.getString("content_hash")),
                            rs.getObject("created_at", OffsetDateTime.class)))
                    .optional();
            if (header.isEmpty()) {
                return Optional.<AssessmentScopeVersion>empty();
            }
            List<String> included = new ArrayList<>();
            List<String> excluded = new ArrayList<>();
            jdbc.sql("""
                    select prefix, included from comply.scope_regulation
                    where tenant_id = :tenant and scope_version_id = :id order by prefix""")
                    .param("tenant", tenant.value())
                    .param("id", scopeVersionId)
                    .query((RowCallbackHandler) rs -> {
                        (rs.getBoolean("included") ? included : excluded).add(rs.getString("prefix"));
                    });
            List<ScopeItem> items = jdbc.sql("""
                    select kind, ref, included, reason from comply.scope_item
                    where tenant_id = :tenant and scope_version_id = :id order by ordinal""")
                    .param("tenant", tenant.value())
                    .param("id", scopeVersionId)
                    .query((rs, row) -> new ScopeItem(ScopeKind.valueOf(rs.getString("kind")), rs.getString("ref"),
                            rs.getBoolean("included"), rs.getString("reason")))
                    .list();
            Header h = header.get();
            return Optional.of(new AssessmentScopeVersion(tenant, scopeVersionId, h.context(), h.supersedes(),
                    included, excluded, items, h.hash(), h.createdAt().toInstant()));
        });
    }

    private record Header(UUID context, UUID supersedes, ContentHash hash, OffsetDateTime createdAt) {
    }
}
