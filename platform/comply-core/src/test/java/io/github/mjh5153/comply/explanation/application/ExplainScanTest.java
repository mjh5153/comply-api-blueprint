package io.github.mjh5153.comply.explanation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.application.port.ExplanationStore;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationError;
import io.github.mjh5153.comply.explanation.domain.ExplanationException;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.ExplanationItem;
import io.github.mjh5153.comply.explanation.domain.ExplanationKey;
import io.github.mjh5153.comply.explanation.domain.ExplanationLimits;
import io.github.mjh5153.comply.explanation.domain.ExplanationStatus;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.InvalidExplanationException;
import io.github.mjh5153.comply.explanation.domain.MonthUsage;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import io.github.mjh5153.comply.inference.application.PromptTemplates;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.Kleene;
import io.github.mjh5153.comply.rules.domain.ReviewStatus;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.TraceNode;
import io.github.mjh5153.comply.scan.application.AcceptCommand;
import io.github.mjh5153.comply.scan.application.AcceptOutcome;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.ScanSettings;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"DEC-EXPLAIN-ONDEMAND", "AGT-19", "SCAN-22", "INV-10", "AC-10", "SEC-06"})
class ExplainScanTest {
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final YearMonth MONTH = YearMonth.of(2026, 11);
    private static final TenantId TENANT = TenantId.of("00000000-0000-0000-0000-0000000000a1");
    private static final CatalogVersionId CATALOG = CatalogVersionId.of("catalog_2026_11_28_1");
    private static final String PROMPT = "explanation.v1";
    private static final String MODEL = "model-x";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final CostModel COST = new CostModel(300, 2500);
    private static final UUID RULE = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final String INPUT_JSON = "{\"scanId\":\"input\"}";
    private static final String GOOD = "good-output";
    private static final String AUTHORITY = "authority-output";
    private static final ContentHash HASH = ContentHash.of("result".getBytes(StandardCharsets.UTF_8));

    private static final ExplanationLimits LIMITS = new ExplanationLimits(2, 10, 10_000, 1_000, 10_000_000L,
            10_000_000_000L);

    private final UUID scanId = UUID.randomUUID();
    private final InMemoryScans scanRows = new InMemoryScans();
    private final InMemoryResults resultRows = new InMemoryResults();
    private final ScanReads reads = new ScanReads(scanRows, resultRows,
            new ScanSettings(Duration.ofHours(1), Duration.ofMinutes(5), 60, Duration.ofDays(7), Set.of(), 100,
                    Duration.ofSeconds(30)), CLOCK);
    private final FakeStore store = new FakeStore();
    private final FakeCodec codec = new FakeCodec();
    private final ScriptedGateway gateway = new ScriptedGateway();
    private final RecordingTelemetry telemetry = new RecordingTelemetry();
    private final EvidenceBundleStore bundles = new EvidenceBundleStore() {
        @Override
        public Optional<EvidenceBundle> find(CatalogVersionId catalog, ContentHash ruleSetHash) {
            return Optional.empty();
        }

        @Override
        public void put(EvidenceBundle bundle) {
            throw new UnsupportedOperationException();
        }
    };

    ExplainScanTest() {
        completedScan(scanId);
        codec.decoded.put(GOOD, new Explanation(List.of(new ExplanationItem(RULE.toString(),
                "This rule applies to the organisation.", List.of("L-1")))));
        codec.decoded.put(AUTHORITY, new Explanation(List.of(new ExplanationItem(RULE.toString(),
                "This rule applies to you. This is legal advice.", List.of("L-1")))));
    }

    private void completedScan(UUID id) {
        Scan scan = Scan.accepted(TENANT, id, UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, null, null),
                ContentHash.of("fp".getBytes(StandardCharsets.UTF_8)), ScanOptions.none().hash(), NOW);
        for (ScanState next : List.of(ScanState.QUEUED, ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE,
                ScanState.PERSISTING, ScanState.COMPLETED)) {
            scan = scan.moveTo(next, NOW);
        }
        scanRows.rows.put(id, scan);
        TraceNode trace = new TraceNode("$", "all", Kleene.TRUE, List.of(), List.of());
        RuleOutcome outcome = new RuleOutcome(RULE, HASH, ApplicabilityStatus.APPLICABLE, Kleene.TRUE,
                ReviewStatus.NOT_REQUIRED, trace, List.of(), List.of(), List.of(), List.of(), List.of("L-1"), NOW,
                "e1");
        resultRows.rows.put(id, new ScanResult(TENANT, id, List.of(outcome), HASH, HASH, "e1", NOW));
    }

    private ExplainScan service(ExplanationLimits limits) {
        return new ExplainScan(reads, bundles, store, gateway, codec, limits, COST, PROMPT, MODEL, TIMEOUT,
                telemetry, CLOCK);
    }

    private static long estimate() {
        return ExplanationLimits.estimateInputTokens(PromptTemplates.render(PROMPT, INPUT_JSON).instructions(),
                INPUT_JSON);
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_successStoresBodyAndChargesBillableUsage() {
        gateway.answer = new ModelResponse(GOOD, 100, 50, 25);

        ExplainScan.Outcome outcome = service(LIMITS).explain(scanId);

        assertThat(outcome.created()).isTrue();
        assertThat(outcome.explanation().status()).isEqualTo(ExplanationStatus.SUCCEEDED);
        assertThat(outcome.explanation().body()).isPresent();
        FakeStore.Row row = store.only();
        assertThat(row.status).isEqualTo(ExplanationStatus.SUCCEEDED);
        assertThat(row.bodyJson).contains(GOOD);
        assertThat(row.costMicros).isEqualTo(COST.costMicros(100, 75));
        assertThat(store.tokens).isEqualTo(175);
        assertThat(store.costMicros).isEqualTo(COST.costMicros(100, 75));
        assertThat(gateway.requests).hasSize(1);
        assertThat(gateway.requests.get(0).maxOutputTokens()).isEqualTo(LIMITS.maxOutputTokens());
        assertThat(telemetry.requests).containsExactly("created:none");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_rejectedOutputIsStoredWithoutBodyAndRaised() {
        gateway.answer = new ModelResponse(AUTHORITY, 100, 50, 0);

        assertThatThrownBy(() -> service(LIMITS).explain(scanId))
                .isInstanceOfSatisfying(ExplanationException.class, e -> {
                    assertThat(e.error()).isEqualTo(ExplanationError.EXPLANATION_REJECTED);
                    assertThat(e.finding()).contains(GateFinding.AUTHORITY);
                });

        FakeStore.Row row = store.only();
        assertThat(row.status).isEqualTo(ExplanationStatus.REJECTED);
        assertThat(row.finding).contains(GateFinding.AUTHORITY);
        assertThat(row.bodyJson).isEmpty();
        assertThat(store.tokens).isEqualTo(150);
        assertThat(telemetry.requests).containsExactly("rejected:authority");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_modelFailureIsFailedAnd503() {
        gateway.failure = new ModelCallException(ModelCallException.Kind.UNAVAILABLE);

        assertThatThrownBy(() -> service(LIMITS).explain(scanId))
                .isInstanceOfSatisfying(ExplanationException.class,
                        e -> assertThat(e.error()).isEqualTo(ExplanationError.MODEL_UNAVAILABLE));

        FakeStore.Row row = store.only();
        assertThat(row.status).isEqualTo(ExplanationStatus.FAILED);
        assertThat(row.finding).contains(GateFinding.MODEL_ERROR);
        assertThat(store.tokens).isEqualTo(estimate());
        assertThat(store.costMicros).isEqualTo(COST.costMicros(estimate(), 0));
        assertThat(telemetry.requests).containsExactly("failed:model_unavailable");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_unexpectedFailureEndsTheRowAndPropagates() {
        IllegalStateException bug = new IllegalStateException("not a model error");
        gateway.failure = bug;

        assertThatThrownBy(() -> service(LIMITS).explain(scanId)).isSameAs(bug);

        FakeStore.Row row = store.only();
        assertThat(row.status).isEqualTo(ExplanationStatus.FAILED);
        assertThat(row.finding).contains(GateFinding.MODEL_ERROR);
        assertThat(store.tokens).isEqualTo(estimate());
        assertThat(telemetry.requests).containsExactly("failed:unexpected");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_lapsedLeaseAtFinishIs503() {
        gateway.answer = new ModelResponse(GOOD, 100, 50, 0);
        store.finishSucceeds = false;

        assertThatThrownBy(() -> service(LIMITS).explain(scanId))
                .isInstanceOfSatisfying(ExplanationException.class,
                        e -> assertThat(e.error()).isEqualTo(ExplanationError.MODEL_UNAVAILABLE));

        assertThat(store.tokens).isEqualTo(150);
        assertThat(telemetry.requests).containsExactly("failed:lease_lapsed");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_cachedReturnsWithoutCallingTheModel() {
        gateway.answer = new ModelResponse(GOOD, 100, 50, 0);
        ExplainScan service = service(LIMITS);
        ExplainScan.Outcome first = service.explain(scanId);

        ExplainScan.Outcome second = service.explain(scanId);

        assertThat(second.created()).isFalse();
        assertThat(second.explanation().explanationId()).isEqualTo(first.explanation().explanationId());
        assertThat(gateway.requests).hasSize(1);
        assertThat(telemetry.requests).containsExactly("created:none", "cached:none");
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_inProgressIs409() {
        store.seed(scanId, ExplanationStatus.IN_PROGRESS, NOW.minusSeconds(5));

        assertThatThrownBy(() -> service(LIMITS).explain(scanId))
                .isInstanceOfSatisfying(ExplanationException.class,
                        e -> assertThat(e.error()).isEqualTo(ExplanationError.EXPLANATION_IN_PROGRESS));
        assertThat(gateway.requests).isEmpty();
    }

    @Test
    @Tag("SCAN-22")
    void SCAN22_notCompletedIs409() {
        UUID working = UUID.randomUUID();
        Scan scan = Scan.accepted(TENANT, working, UUID.randomUUID(), UUID.randomUUID(),
                new PinnedVersions(CATALOG, RulesetVersionId.boundTo(CATALOG), "engine/1", null, null, null),
                ContentHash.of("fp".getBytes(StandardCharsets.UTF_8)), ScanOptions.none().hash(), NOW);
        scanRows.rows.put(working, scan.moveTo(ScanState.QUEUED, NOW).moveTo(ScanState.EVALUATING, NOW));

        assertThatThrownBy(() -> service(LIMITS).explain(working))
                .isInstanceOfSatisfying(ExplanationException.class,
                        e -> assertThat(e.error()).isEqualTo(ExplanationError.SCAN_NOT_COMPLETED));
        assertThat(gateway.requests).isEmpty();
        assertThat(store.rows).isEmpty();
    }

    @Test
    @Tag("SEC-06")
    void SEC06_lapsedLeaseIsFailedAndChargedTheCallMaximum() {
        FakeStore.Row stale = store.seed(scanId, ExplanationStatus.IN_PROGRESS, NOW.minus(TIMEOUT.multipliedBy(2))
                .minusSeconds(1));
        gateway.answer = new ModelResponse(GOOD, 100, 50, 0);

        ExplainScan.Outcome outcome = service(LIMITS).explain(scanId);

        assertThat(stale.status).isEqualTo(ExplanationStatus.FAILED);
        assertThat(stale.finding).contains(GateFinding.LEASE_LAPSED);
        assertThat(outcome.created()).isTrue();
        assertThat(store.tokens).isEqualTo(LIMITS.callMaxTokens() + 150);
        assertThat(store.costMicros).isEqualTo(LIMITS.callMaxCostMicros(COST) + COST.costMicros(100, 50));
    }

    @Test
    @Tag("SEC-06")
    void SEC06_refusalsCarryRetryAfter() {
        UUID other = UUID.randomUUID();

        store.seed(other, ExplanationStatus.IN_PROGRESS, NOW.minusSeconds(5));
        assertThatThrownBy(() -> service(new ExplanationLimits(1, 10, 10_000, 1_000, 10_000_000L, 10_000_000_000L))
                .explain(scanId)).isInstanceOfSatisfying(ExplanationException.class, e -> {
                    assertThat(e.error()).isEqualTo(ExplanationError.EXPLANATION_CONCURRENCY_LIMITED);
                    assertThat(e.retryAfter()).contains(Duration.ofSeconds(30));
                });

        store.rows.clear();
        store.seed(other, ExplanationStatus.SUCCEEDED, NOW.minusSeconds(10));
        assertThatThrownBy(() -> service(new ExplanationLimits(2, 1, 10_000, 1_000, 10_000_000L, 10_000_000_000L))
                .explain(scanId)).isInstanceOfSatisfying(ExplanationException.class, e -> {
                    assertThat(e.error()).isEqualTo(ExplanationError.EXPLANATION_RATE_LIMITED);
                    assertThat(e.retryAfter()).contains(Duration.ofSeconds(60));
                });

        store.rows.clear();
        assertThatThrownBy(() -> service(new ExplanationLimits(2, 10, 10_000, 1_000, 100L, 10_000_000_000L))
                .explain(scanId)).isInstanceOfSatisfying(ExplanationException.class, e -> {
                    assertThat(e.error()).isEqualTo(ExplanationError.EXPLANATION_BUDGET_EXCEEDED);
                    assertThat(e.retryAfter()).contains(Duration.ofHours(36));
                });
        assertThat(gateway.requests).isEmpty();
    }

    @Test
    @Tag("INV-10")
    @Tag("AC-10")
    void INV10_AC10_explanationLeavesTheResultUntouched() {
        gateway.answer = new ModelResponse(GOOD, 100, 50, 0);
        ScanResult before = resultRows.rows.get(scanId);
        Scan scanBefore = scanRows.rows.get(scanId);

        service(LIMITS).explain(scanId);

        assertThat(resultRows.rows.get(scanId)).isSameAs(before);
        assertThat(resultRows.rows.get(scanId).contentHash()).isEqualTo(before.contentHash());
        assertThat(scanRows.rows.get(scanId)).isEqualTo(scanBefore);
        assertThat(resultRows.inserts).isZero();
    }

    private static final class InMemoryScans implements ScanRepository {
        final Map<UUID, Scan> rows = new HashMap<>();

        @Override
        public AcceptOutcome accept(AcceptCommand command) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Scan> find(UUID scanId) {
            return Optional.ofNullable(rows.get(scanId));
        }

        @Override
        public boolean update(Scan next, long expectedVersion) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertOutbox(OutboxEvent event) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class InMemoryResults implements ScanResultRepository {
        final Map<UUID, ScanResult> rows = new HashMap<>();
        int inserts;

        @Override
        public void insert(ScanResult result) {
            inserts++;
        }

        @Override
        public Optional<ScanResult> find(UUID scanId) {
            return Optional.ofNullable(rows.get(scanId));
        }
    }

    /** The encoded input is a constant; decode maps an output text to its explanation. */
    private static final class FakeCodec implements ExplanationCodec {
        final Map<String, Explanation> decoded = new HashMap<>();

        @Override
        public String encodeInput(ExplanationInput input) {
            return INPUT_JSON;
        }

        @Override
        public Explanation decode(String outputJson) {
            Explanation e = decoded.get(outputJson);
            if (e == null) {
                throw new InvalidExplanationException();
            }
            return e;
        }
    }

    private static final class ScriptedGateway implements ModelGateway {
        final List<ModelRequest> requests = new ArrayList<>();
        ModelResponse answer;
        RuntimeException failure;

        @Override
        public ModelResponse invoke(ModelRequest request) {
            requests.add(request);
            if (failure != null) {
                throw failure;
            }
            return answer;
        }
    }

    private static final class RecordingTelemetry implements ExplanationTelemetry {
        final List<String> requests = new ArrayList<>();

        @Override
        public void request(String outcome, String reason) {
            requests.add(outcome + ":" + reason);
        }

        @Override
        public void tokens(long input, long output, long thinking) {
        }

        @Override
        public void costMicros(long micros) {
        }
    }

    /** Rows match a key by scan id, prompt and model; the hashes are constant in these tests. */
    private final class FakeStore implements ExplanationStore {
        final List<Row> rows = new ArrayList<>();
        boolean finishSucceeds = true;
        long tokens;
        long costMicros;

        final class Row {
            final UUID id = UUID.randomUUID();
            final UUID scan;
            ExplanationStatus status;
            Optional<GateFinding> finding = Optional.empty();
            Optional<String> bodyJson = Optional.empty();
            long costMicros;
            final Instant createdAt;

            Row(UUID scan, ExplanationStatus status, Instant createdAt) {
                this.scan = scan;
                this.status = status;
                this.createdAt = createdAt;
            }

            StoredExplanation stored() {
                ExplanationKey key = new ExplanationKey(scan, HASH, HASH, PROMPT, MODEL);
                return new StoredExplanation(id, key, status, finding,
                        bodyJson.map(GOOD::equals).orElse(false)
                                ? Optional.of(codec.decode(GOOD)) : Optional.empty(), createdAt);
            }
        }

        Row seed(UUID scan, ExplanationStatus status, Instant createdAt) {
            Row row = new Row(scan, status, createdAt);
            rows.add(row);
            return row;
        }

        Row only() {
            assertThat(rows).hasSize(1);
            return rows.get(0);
        }

        @Override
        public <T> T withUsageLock(YearMonth month, Instant now, Duration lease, long lapsedChargeTokens,
                long lapsedChargeCostMicros, Function<UsageWindow, T> work) {
            for (Row row : rows) {
                if (row.status == ExplanationStatus.IN_PROGRESS && row.createdAt.isBefore(now.minus(lease))) {
                    row.status = ExplanationStatus.FAILED;
                    row.finding = Optional.of(GateFinding.LEASE_LAPSED);
                    tokens += lapsedChargeTokens;
                    costMicros += lapsedChargeCostMicros;
                }
            }
            return work.apply(new UsageWindow() {
                @Override
                public MonthUsage usage(Instant at) {
                    long inFlight = rows.stream().filter(r -> r.status == ExplanationStatus.IN_PROGRESS).count();
                    long lastMinute = rows.stream().filter(r -> !r.createdAt.isBefore(at.minusSeconds(60))).count();
                    return new MonthUsage(tokens, costMicros, (int) inFlight, (int) lastMinute);
                }

                @Override
                public Optional<UUID> reserve(ExplanationKey key, Instant createdAt) {
                    boolean taken = rows.stream().anyMatch(r -> r.scan.equals(key.scanId())
                            && (r.status == ExplanationStatus.IN_PROGRESS || r.status == ExplanationStatus.SUCCEEDED));
                    if (taken) {
                        return Optional.empty();
                    }
                    return Optional.of(seed(key.scanId(), ExplanationStatus.IN_PROGRESS, createdAt).id);
                }
            });
        }

        @Override
        public Optional<StoredExplanation> live(ExplanationKey key) {
            return rows.stream().filter(r -> r.scan.equals(key.scanId())
                    && (r.status == ExplanationStatus.IN_PROGRESS || r.status == ExplanationStatus.SUCCEEDED))
                    .findFirst().map(Row::stored);
        }

        @Override
        public Optional<StoredExplanation> latestSucceeded(UUID scan, String promptVersion, String modelId) {
            return rows.stream().filter(r -> r.scan.equals(scan) && r.status == ExplanationStatus.SUCCEEDED)
                    .reduce((a, b) -> b).map(Row::stored);
        }

        @Override
        public boolean finish(UUID explanationId, ExplanationStatus status, Optional<GateFinding> finding,
                Optional<String> bodyJson, ModelResponse usage, long cost, long latencyMs, Instant finishedAt) {
            Row row = rows.stream().filter(r -> r.id.equals(explanationId)).findFirst().orElseThrow();
            row.status = status;
            row.finding = finding;
            row.bodyJson = bodyJson;
            row.costMicros = cost;
            return finishSucceeds;
        }

        @Override
        public void addUsage(YearMonth month, long addTokens, long addCostMicros) {
            assertThat(month).isEqualTo(MONTH);
            tokens += addTokens;
            costMicros += addCostMicros;
        }
    }
}
