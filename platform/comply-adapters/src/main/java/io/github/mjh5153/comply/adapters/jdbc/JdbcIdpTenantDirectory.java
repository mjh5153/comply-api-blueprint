package io.github.mjh5153.comply.adapters.jdbc;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.identity.IdpTenantDirectory;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Reads comply.idp_tenant (shared, no RLS: the tenant is not known yet). Exact match, no trimming. A missing row, a
 * blank ID or any database error gives empty, so the caller refuses the token (SEC-04).
 */
@Implements({"DEC-IDP", "SEC-04"})
public final class JdbcIdpTenantDirectory implements IdpTenantDirectory {
    private static final Logger LOG = LoggerFactory.getLogger(JdbcIdpTenantDirectory.class);
    private final JdbcClient jdbc;

    public JdbcIdpTenantDirectory(DataSource dataSource) {
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public Optional<TenantId> tenantFor(String idpTenantId) {
        if (idpTenantId == null || idpTenantId.isBlank()) {
            return Optional.empty();
        }
        try {
            return jdbc.sql("select comply_tenant_id from comply.idp_tenant where idp_tenant_id = :id")
                    .param("id", idpTenantId)
                    .query(UUID.class)
                    .optional()
                    .map(TenantId::new);
        } catch (DataAccessException e) {
            LOG.warn("idp tenant lookup failed", kv("event", "idp_tenant_lookup_failed"));
            return Optional.empty();
        }
    }
}
