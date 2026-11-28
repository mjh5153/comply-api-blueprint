package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.domain.AssertionMethod;
import io.github.mjh5153.comply.scan.domain.AssertionSource;
import io.github.mjh5153.comply.scan.domain.FactAssertion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.VerificationStatus;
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
import org.springframework.jdbc.core.simple.JdbcClient;

/** Operating context versions and their assertions, one transaction per call, under the tenant's RLS (DATA-13). */
@Implements({"DOM-02", "DATA-13", "SEC-03", "SEC-08"})
public final class JdbcContextRepository implements ContextRepository {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectReader VALUE = JSON.readerFor(JsonNode.class)
            .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public JdbcContextRepository(TenantScopedJdbc scoped, DataSource dataSource) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public void insert(OperatingContextVersion version) {
        TenantGuard.requireSameTenant(version.tenantId());
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, version.tenantId());
            jdbc.sql("""
                    insert into comply.operating_context_version
                        (tenant_id, context_version_id, supersedes, content_hash, created_at)
                    values (:tenant, :id, :supersedes, :hash, :created)""")
                    .param("tenant", version.tenantId().value())
                    .param("id", version.contextVersionId())
                    .param("supersedes", version.supersedes(), Types.OTHER)
                    .param("hash", version.contentHash().value())
                    .param("created", version.createdAt().atOffset(ZoneOffset.UTC))
                    .update();
            List<FactAssertion> assertions = version.assertions();
            for (int ordinal = 0; ordinal < assertions.size(); ordinal++) {
                insertAssertion(version, ordinal, assertions.get(ordinal));
            }
            return null;
        });
    }

    private void insertAssertion(OperatingContextVersion version, int ordinal, FactAssertion a) {
        jdbc.sql("""
                insert into comply.fact_assertion
                    (tenant_id, context_version_id, ordinal, fact_id, fact_version, subject, value_state, value,
                     source, method, observed_at, received_at, verification, verifier_ref, evidence_ref, late)
                values (:tenant, :context, :ordinal, :fact, :factVersion, :subject, :state, cast(:value as jsonb),
                        :source, :method, :observed, :received, :verification, :verifier, :evidence, :late)""")
                .param("tenant", version.tenantId().value())
                .param("context", version.contextVersionId())
                .param("ordinal", ordinal)
                .param("fact", a.factId())
                .param("factVersion", a.factVersion())
                .param("subject", a.subject())
                .param("state", stateOf(a.value()))
                .param("value", valueJson(a.value()), Types.VARCHAR)
                .param("source", a.source().name())
                .param("method", a.method().name())
                .param("observed", a.observedAt().atOffset(ZoneOffset.UTC))
                .param("received", a.receivedAt().atOffset(ZoneOffset.UTC))
                .param("verification", a.verification().name())
                .param("verifier", a.verifierRef(), Types.VARCHAR)
                .param("evidence", a.evidenceRef(), Types.VARCHAR)
                .param("late", a.late())
                .update();
    }

    @Override
    public Optional<OperatingContextVersion> find(UUID contextVersionId) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            Optional<Header> header = jdbc.sql("""
                    select supersedes, content_hash, created_at from comply.operating_context_version
                    where tenant_id = :tenant and context_version_id = :id""")
                    .param("tenant", tenant.value())
                    .param("id", contextVersionId)
                    .query((rs, row) -> new Header(rs.getObject("supersedes", UUID.class),
                            ContentHash.parse(rs.getString("content_hash")),
                            rs.getObject("created_at", OffsetDateTime.class)))
                    .optional();
            if (header.isEmpty()) {
                return Optional.<OperatingContextVersion>empty();
            }
            List<FactAssertion> assertions = new ArrayList<>(jdbc.sql("""
                    select fact_id, fact_version, subject, value_state, value::text as value_json, source, method,
                           observed_at, received_at, verification, verifier_ref, evidence_ref, late
                    from comply.fact_assertion
                    where tenant_id = :tenant and context_version_id = :id order by ordinal""")
                    .param("tenant", tenant.value())
                    .param("id", contextVersionId)
                    .query((rs, row) -> new FactAssertion(rs.getString("fact_id"), rs.getInt("fact_version"),
                            rs.getString("subject"), valueOf(rs.getString("value_state"), rs.getString("value_json")),
                            AssertionSource.valueOf(rs.getString("source")),
                            AssertionMethod.valueOf(rs.getString("method")),
                            rs.getObject("observed_at", OffsetDateTime.class).toInstant(),
                            rs.getObject("received_at", OffsetDateTime.class).toInstant(),
                            VerificationStatus.valueOf(rs.getString("verification")), rs.getString("verifier_ref"),
                            rs.getString("evidence_ref"), rs.getBoolean("late")))
                    .list());
            Header h = header.get();
            return Optional.of(new OperatingContextVersion(tenant, contextVersionId, h.supersedes(), assertions,
                    h.hash(), h.createdAt().toInstant()));
        });
    }

    private record Header(UUID supersedes, ContentHash hash, OffsetDateTime createdAt) {
    }

    private static String stateOf(FactValue value) {
        if (value instanceof FactValue.Known) {
            return "KNOWN";
        }
        return value instanceof FactValue.Unknown ? "UNKNOWN" : "ABSENT";
    }

    /** Boolean as true/false, a number in plain notation, a string JSON-quoted; null unless the value is known. */
    static String valueJson(FactValue value) {
        if (!(value instanceof FactValue.Known known)) {
            return null;
        }
        Object raw = known.value();
        if (raw instanceof java.math.BigDecimal number) {
            return number.toPlainString();
        }
        try {
            return JSON.writeValueAsString(raw);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("a Boolean or String always serializes");
        }
    }

    static FactValue valueOf(String state, String json) {
        switch (state) {
            case "UNKNOWN":
                return FactValue.UNKNOWN;
            case "ABSENT":
                return FactValue.ABSENT;
            default:
                try {
                    JsonNode node = VALUE.readValue(json);
                    if (node.isBoolean()) {
                        return FactValue.known(node.booleanValue());
                    }
                    if (node.isNumber()) {
                        return FactValue.known(node.decimalValue());
                    }
                    return FactValue.known(node.textValue());
                } catch (java.io.IOException e) {
                    throw new IllegalStateException("fact_assertion.value is JSON by its column type");
                }
        }
    }
}
