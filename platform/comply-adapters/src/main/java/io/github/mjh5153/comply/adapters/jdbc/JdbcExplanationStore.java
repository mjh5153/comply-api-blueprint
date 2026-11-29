package io.github.mjh5153.comply.adapters.jdbc;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.application.port.ExplanationStore;
import io.github.mjh5153.comply.explanation.domain.ExplanationKey;
import io.github.mjh5153.comply.explanation.domain.ExplanationStatus;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.MonthUsage;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The current tenant's explanation rows and monthly model usage, on the API pool under the tenant binding and RLS
 * (SCAN-22, SEC-06). Writes use only the columns V10 grants {@code api_rw} to update. The usage lock is the row of
 * {@code tenant_model_usage} for the month, taken with {@code FOR UPDATE}: requests of one tenant check their limits and
 * reserve their IN_PROGRESS row one at a time, and the model call happens after the lock is released.
 *
 * <p>As a derived copy the rows hold nothing that cannot be asked for again, but they are deleted by the disposer's
 * {@code explanations} step, which runs before the {@code caches} step; so {@link #purge}, {@link #invalidate} and
 * {@link #rebuild} do nothing here (INV-13, DATA-25).
 */
@Implements({"SCAN-22", "SEC-06", "INV-13", "DATA-25"})
public final class JdbcExplanationStore implements ExplanationStore, DerivedCopy {
    private static final String COLUMNS = "explanation_id, scan_id, result_hash, evidence_hash, prompt_version, model_id,"
            + " status, finding_code, body::text as body_text, created_at";

    private final TenantScopedJdbc scoped;
    private final DataSource dataSource;
    private final JdbcClient jdbc;
    private final ExplanationCodec codec;

    public JdbcExplanationStore(TenantScopedJdbc scoped, DataSource dataSource, ExplanationCodec codec) {
        this.scoped = Objects.requireNonNull(scoped, "scoped");
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.jdbc = JdbcClient.create(dataSource);
        this.codec = Objects.requireNonNull(codec, "codec");
    }

    @Override
    public <T> T withUsageLock(YearMonth month, Instant now, Duration lease, long lapsedChargeTokens,
            long lapsedChargeCostMicros, Function<UsageWindow, T> work) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            java.time.LocalDate first = month.atDay(1);
            jdbc.sql("insert into comply.tenant_model_usage (tenant_id, month)"
                    + " values (comply.current_tenant_id(), :month) on conflict do nothing")
                    .param("month", first).update();
            jdbc.sql("select tokens from comply.tenant_model_usage where month = :month for update")
                    .param("month", first).query(Long.class).single();
            int lapsed = jdbc.sql("""
                    update comply.scan_explanation set status = 'FAILED', finding_code = 'LEASE_LAPSED',
                        finished_at = :now
                    where status = 'IN_PROGRESS' and created_at < :cutoff""")
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .param("cutoff", now.minus(lease).atOffset(ZoneOffset.UTC))
                    .update();
            if (lapsed > 0) {
                jdbc.sql("""
                        update comply.tenant_model_usage set tokens = tokens + :tokens,
                            cost_micros = cost_micros + :cost
                        where month = :month""")
                        .param("tokens", lapsed * lapsedChargeTokens)
                        .param("cost", lapsed * lapsedChargeCostMicros)
                        .param("month", first).update();
            }
            return work.apply(new Window(first));
        });
    }

    private final class Window implements UsageWindow {
        private final java.time.LocalDate month;

        Window(java.time.LocalDate month) {
            this.month = month;
        }

        @Override
        public MonthUsage usage(Instant now) {
            return jdbc.sql("""
                    select u.tokens, u.cost_micros,
                        (select count(*) from comply.scan_explanation where status = 'IN_PROGRESS') as in_flight,
                        (select count(*) from comply.scan_explanation where created_at >= :since) as last_minute
                    from comply.tenant_model_usage u where u.month = :month""")
                    .param("since", now.minusSeconds(60).atOffset(ZoneOffset.UTC))
                    .param("month", month)
                    .query((rs, n) -> new MonthUsage(rs.getLong("tokens"), rs.getLong("cost_micros"),
                            rs.getInt("in_flight"), rs.getInt("last_minute")))
                    .single();
        }

        @Override
        public Optional<UUID> reserve(ExplanationKey key, Instant createdAt) {
            UUID id = UUID.randomUUID();
            // ON CONFLICT on the live-key index instead of catching 23505: the transaction survives a duplicate.
            int inserted = jdbc.sql("""
                    insert into comply.scan_explanation (tenant_id, explanation_id, scan_id, result_hash,
                        evidence_hash, prompt_version, model_id, status, created_at)
                    values (comply.current_tenant_id(), :id, :scan, :rh, :eh, :prompt, :model, 'IN_PROGRESS', :created)
                    on conflict (tenant_id, scan_id, result_hash, evidence_hash, prompt_version, model_id)
                        where status in ('IN_PROGRESS', 'SUCCEEDED') do nothing""")
                    .param("id", id).param("scan", key.scanId())
                    .param("rh", key.resultHash().value()).param("eh", key.evidenceHash().value())
                    .param("prompt", key.promptVersion()).param("model", key.modelId())
                    .param("created", createdAt.atOffset(ZoneOffset.UTC))
                    .update();
            return inserted == 1 ? Optional.of(id) : Optional.empty();
        }
    }

    @Override
    public Optional<StoredExplanation> live(ExplanationKey key) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            return jdbc.sql("select " + COLUMNS + """
                     from comply.scan_explanation
                    where scan_id = :scan and result_hash = :rh and evidence_hash = :eh
                      and prompt_version = :prompt and model_id = :model
                      and status in ('IN_PROGRESS', 'SUCCEEDED')""")
                    .param("scan", key.scanId()).param("rh", key.resultHash().value())
                    .param("eh", key.evidenceHash().value()).param("prompt", key.promptVersion())
                    .param("model", key.modelId())
                    .query((rs, n) -> read(rs)).optional();
        });
    }

    @Override
    public Optional<StoredExplanation> latestSucceeded(UUID scanId, String promptVersion, String modelId) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        return scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            return jdbc.sql("select " + COLUMNS + """
                     from comply.scan_explanation
                    where scan_id = :scan and prompt_version = :prompt and model_id = :model and status = 'SUCCEEDED'
                    order by created_at desc limit 1""")
                    .param("scan", scanId).param("prompt", promptVersion).param("model", modelId)
                    .query((rs, n) -> read(rs)).optional();
        });
    }

    /**
     * Ends an IN_PROGRESS row. The row must still be IN_PROGRESS: one that lapsed while the model ran was already
     * failed and charged by the lock, and is not revived.
     */
    @Override
    public void finish(UUID explanationId, ExplanationStatus status, Optional<GateFinding> finding,
            Optional<String> bodyJson, ModelResponse usage, long costMicros, long latencyMs, Instant finishedAt) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            int updated = jdbc.sql("""
                    update comply.scan_explanation set status = :status, finding_code = :finding,
                        body = cast(:body as jsonb), input_tokens = :in, output_tokens = :out,
                        thinking_tokens = :thinking, cost_micros = :cost, latency_ms = :latency,
                        finished_at = :finished
                    where explanation_id = :id and status = 'IN_PROGRESS'""")
                    .param("status", status.name())
                    .param("finding", finding.map(Enum::name).orElse(null))
                    .param("body", bodyJson.orElse(null))
                    .param("in", usage.inputTokens()).param("out", usage.outputTokens())
                    .param("thinking", usage.thinkingTokens()).param("cost", costMicros)
                    .param("latency", (int) Math.min(Integer.MAX_VALUE, latencyMs))
                    .param("finished", finishedAt.atOffset(ZoneOffset.UTC))
                    .param("id", explanationId)
                    .update();
            if (updated != 1) {
                throw new IllegalStateException("explanation is no longer in progress");
            }
            return null;
        });
    }

    @Override
    public void addUsage(YearMonth month, long tokens, long costMicros) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        scoped.inCurrentTenant(() -> {
            TenantScopedJdbc.requireBoundTo(dataSource, tenant);
            jdbc.sql("""
                    insert into comply.tenant_model_usage (tenant_id, month, tokens, cost_micros)
                    values (comply.current_tenant_id(), :month, :tokens, :cost)
                    on conflict (tenant_id, month) do update
                        set tokens = comply.tenant_model_usage.tokens + excluded.tokens,
                            cost_micros = comply.tenant_model_usage.cost_micros + excluded.cost_micros""")
                    .param("month", month.atDay(1)).param("tokens", tokens).param("cost", costMicros)
                    .update();
            return null;
        });
    }

    private StoredExplanation read(ResultSet rs) throws SQLException {
        ExplanationKey key = new ExplanationKey(rs.getObject("scan_id", UUID.class),
                ContentHash.parse(rs.getString("result_hash")), ContentHash.parse(rs.getString("evidence_hash")),
                rs.getString("prompt_version"), rs.getString("model_id"));
        String finding = rs.getString("finding_code");
        String body = rs.getString("body_text");
        return new StoredExplanation(rs.getObject("explanation_id", UUID.class), key,
                ExplanationStatus.valueOf(rs.getString("status")),
                Optional.ofNullable(finding).map(GateFinding::valueOf),
                Optional.ofNullable(body).map(codec::decode),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    @Override
    public String name() {
        return "scan_explanation";
    }

    /** Nothing to rebuild: an explanation is asked for again on demand. */
    @Override
    public void rebuild(String fromVersion) {
    }

    /** The disposer's {@code explanations} step deletes these rows, before its {@code caches} step. */
    @Override
    public void invalidate(String key) {
    }

    /** The disposer's {@code explanations} step deletes these rows, before its {@code caches} step. */
    @Override
    public void purge(TenantId tenantId) {
    }
}
