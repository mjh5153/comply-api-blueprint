package io.github.mjh5153.comply.adapters.jdbc;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.Kleene;
import io.github.mjh5153.comply.rules.domain.ReviewStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.application.TenantGuard;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The scan result and its per-rule rows, written once and read under the tenant's RLS (SCAN-05, SCAN-19). The summary
 * row and the rule rows commit together; a second insert for the same scan changes nothing.
 */
@Implements({"SCAN-05", "SCAN-19", "SCAN-21", "SEC-03"})
public final class JdbcScanResultRepository implements ScanResultRepository {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;

    public JdbcScanResultRepository(TenantScopedJdbc scoped, DataSource dataSource) {
        this.scoped = scoped;
        this.dataSource = dataSource;
        this.jdbc = JdbcClient.create(dataSource);
    }

    @Override
    public void insert(ScanResult result) {
        TenantId tenant = result.tenantId();
        TenantGuard.requireSameTenant(tenant);
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            Map<ApplicabilityStatus, Integer> counts = result.counts();
            int inserted = jdbc.sql("""
                    insert into comply.scan_result (tenant_id, scan_id, rule_count, applicable_count,
                        not_applicable_count, exempt_count, out_of_scope_count, requires_more_information_count,
                        potentially_applicable_count, content_hash, evidence_bundle_hash, engine_version, evaluated_at)
                    values (:tenant, :scan, :rules, :applicable, :notApplicable, :exempt, :outOfScope, :more,
                        :potential, :contentHash, :bundleHash, :engine, :evaluated)
                    on conflict (tenant_id, scan_id) do nothing""")
                    .param("tenant", tenant.value())
                    .param("scan", result.scanId())
                    .param("rules", result.outcomes().size())
                    .param("applicable", counts.get(ApplicabilityStatus.APPLICABLE))
                    .param("notApplicable", counts.get(ApplicabilityStatus.NOT_APPLICABLE))
                    .param("exempt", counts.get(ApplicabilityStatus.EXEMPT))
                    .param("outOfScope", counts.get(ApplicabilityStatus.OUT_OF_SCOPE))
                    .param("more", counts.get(ApplicabilityStatus.REQUIRES_MORE_INFORMATION))
                    .param("potential", counts.get(ApplicabilityStatus.POTENTIALLY_APPLICABLE))
                    .param("contentHash", result.contentHash().value())
                    .param("bundleHash", result.evidenceBundleHash().value())
                    .param("engine", result.engineVersion())
                    .param("evaluated", result.evaluatedAt().atOffset(ZoneOffset.UTC))
                    .update();
            if (inserted == 1) {
                for (RuleOutcome outcome : result.outcomes()) {
                    insertOutcome(tenant, result.scanId(), outcome);
                }
            }
            return null;
        });
    }

    @Override
    public Optional<ScanResult> find(UUID scanId) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            Optional<Summary> summary = jdbc.sql("""
                    select content_hash, evidence_bundle_hash, engine_version, evaluated_at
                      from comply.scan_result where tenant_id = :tenant and scan_id = :scan""")
                    .param("tenant", tenant.value())
                    .param("scan", scanId)
                    .query((rs, row) -> new Summary(ContentHash.parse(rs.getString("content_hash")),
                            ContentHash.parse(rs.getString("evidence_bundle_hash")), rs.getString("engine_version"),
                            rs.getObject("evaluated_at", OffsetDateTime.class).toInstant()))
                    .optional();
            if (summary.isEmpty()) {
                return Optional.<ScanResult>empty();
            }
            List<RuleOutcome> outcomes = jdbc.sql("""
                    select rule_id, predicate_hash, result, value, review_status, cast(trace as text) as trace,
                           matched, unmatched, facts_used, missing_facts, locators, engine_version, evaluated_at
                      from comply.applicability_result where tenant_id = :tenant and scan_id = :scan
                     order by rule_id""")
                    .param("tenant", tenant.value())
                    .param("scan", scanId)
                    .query((rs, row) -> outcome(rs))
                    .list();
            Summary s = summary.get();
            return Optional.of(new ScanResult(tenant, scanId, outcomes, s.contentHash(), s.bundleHash(),
                    s.engineVersion(), s.evaluatedAt()));
        });
    }

    private void insertOutcome(TenantId tenant, UUID scanId, RuleOutcome o) {
        jdbc.sql("""
                insert into comply.applicability_result (tenant_id, scan_id, rule_id, predicate_hash, result, value,
                    review_status, trace, matched, unmatched, facts_used, missing_facts, locators, engine_version,
                    evaluated_at)
                values (:tenant, :scan, :rule, :predicate, :result, :value, :review, cast(:trace as jsonb), :matched,
                    :unmatched, :facts, :missing, :locators, :engine, :evaluated)""")
                .param("tenant", tenant.value())
                .param("scan", scanId)
                .param("rule", o.ruleId())
                .param("predicate", o.predicateHash().value())
                .param("result", o.status().name())
                .param("value", o.value().name())
                .param("review", o.reviewStatus().name())
                .param("trace", traceJson(o.trace()))
                .param("matched", o.matched().toArray(String[]::new))
                .param("unmatched", o.unmatched().toArray(String[]::new))
                .param("facts", o.factsUsed().toArray(String[]::new))
                .param("missing", o.missingFacts().toArray(String[]::new))
                .param("locators", o.locators().toArray(String[]::new))
                .param("engine", o.engineVersion())
                .param("evaluated", o.evaluatedAt().atOffset(ZoneOffset.UTC))
                .update();
    }

    private static String traceJson(TraceNode node) {
        try {
            return JSON.writeValueAsString(toNode(node));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("trace is not serializable", e);
        }
    }

    private static ObjectNode toNode(TraceNode node) {
        ObjectNode json = JSON.createObjectNode();
        json.put("path", node.path());
        json.put("op", node.op());
        json.put("value", node.value().name());
        ArrayNode facts = json.putArray("factsRead");
        node.factsRead().forEach(facts::add);
        ArrayNode children = json.putArray("children");
        node.children().forEach(child -> children.add(toNode(child)));
        return json;
    }

    private static TraceNode fromNode(JsonNode json) {
        List<String> facts = new ArrayList<>();
        json.path("factsRead").forEach(f -> facts.add(f.asText()));
        List<TraceNode> children = new ArrayList<>();
        json.path("children").forEach(c -> children.add(fromNode(c)));
        return new TraceNode(json.path("path").asText(), json.path("op").asText(),
                Kleene.valueOf(json.path("value").asText()), facts, children);
    }

    private static RuleOutcome outcome(ResultSet rs) throws SQLException {
        try {
            return new RuleOutcome(rs.getObject("rule_id", UUID.class), ContentHash.parse(rs.getString("predicate_hash")),
                    ApplicabilityStatus.valueOf(rs.getString("result")), Kleene.valueOf(rs.getString("value")),
                    ReviewStatus.valueOf(rs.getString("review_status")),
                    fromNode(JSON.readTree(rs.getString("trace"))), strings(rs, "matched"), strings(rs, "unmatched"),
                    strings(rs, "facts_used"), strings(rs, "missing_facts"), strings(rs, "locators"),
                    rs.getObject("evaluated_at", OffsetDateTime.class).toInstant(), rs.getString("engine_version"));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("stored trace is not readable", e);
        }
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        return List.of((String[]) rs.getArray(column).getArray());
    }

    private record Summary(ContentHash contentHash, ContentHash bundleHash, String engineVersion,
                           java.time.Instant evaluatedAt) {
    }
}
