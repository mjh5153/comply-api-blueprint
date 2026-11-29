package io.github.mjh5153.comply.explanation.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.application.port.ExplanationStore;
import io.github.mjh5153.comply.explanation.domain.ExplanationError;
import io.github.mjh5153.comply.explanation.domain.ExplanationException;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.ExplanationKey;
import io.github.mjh5153.comply.explanation.domain.ExplanationLimits;
import io.github.mjh5153.comply.explanation.domain.ExplanationStatus;
import io.github.mjh5153.comply.explanation.domain.GateFinding;
import io.github.mjh5153.comply.explanation.domain.StoredExplanation;
import io.github.mjh5153.comply.inference.application.PromptTemplates;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.CostModel;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Explains a completed scan's stored result on request (DEC-EXPLAIN-ONDEMAND, AGT-19). It reads the result and its
 * evidence and writes only an explanation row and the tenant's usage: it holds no result repository and no scan
 * execution, so the result, its hash and the scan state cannot change (INV-10, AC-10). Limits are checked and the
 * IN_PROGRESS row reserved under the usage lock; the model is called outside it (SEC-06). Telemetry carries codes,
 * counts and costs only.
 */
@Implements({"DEC-EXPLAIN-ONDEMAND", "AGT-19", "SCAN-22", "INV-10", "AC-10", "SEC-06"})
public final class ExplainScan {
    static final Duration CONCURRENCY_RETRY_AFTER = Duration.ofSeconds(30);
    static final Duration RATE_RETRY_AFTER = Duration.ofSeconds(60);

    /** The explanation, and whether this request made it (201) or found it stored (200). */
    public record Outcome(StoredExplanation explanation, boolean created) {
    }

    /** What the usage lock decided: a refusal, or the reserved row, or neither when the key was already taken. */
    private record Reservation(Optional<ExplanationError> refusal, Optional<UUID> explanationId) {
    }

    private final ScanReads scans;
    private final EvidenceBundleStore bundles;
    private final ExplanationStore store;
    private final ModelGateway gateway;
    private final ExplanationCodec codec;
    private final ExplanationLimits limits;
    private final CostModel cost;
    private final String promptVersion;
    private final String modelId;
    private final Duration lease;
    private final ExplanationTelemetry telemetry;
    private final Clock clock;

    /** {@code timeout} is the model call timeout; a row IN_PROGRESS for twice that has lapsed. */
    public ExplainScan(ScanReads scans, EvidenceBundleStore bundles, ExplanationStore store, ModelGateway gateway,
            ExplanationCodec codec, ExplanationLimits limits, CostModel cost, String promptVersion, String modelId,
            Duration timeout, ExplanationTelemetry telemetry, Clock clock) {
        this.scans = Objects.requireNonNull(scans, "scans");
        this.bundles = Objects.requireNonNull(bundles, "bundles");
        this.store = Objects.requireNonNull(store, "store");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.limits = Objects.requireNonNull(limits, "limits");
        this.cost = Objects.requireNonNull(cost, "cost");
        this.promptVersion = Objects.requireNonNull(promptVersion, "promptVersion");
        this.modelId = Objects.requireNonNull(modelId, "modelId");
        this.lease = Objects.requireNonNull(timeout, "timeout").multipliedBy(2);
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Outcome explain(UUID scanId) {
        Scan scan = scans.status(scanId);
        // completedAt is set exactly when the scan is COMPLETED (Scan's own invariant).
        if (scan.completedAt() == null) {
            throw refused(ExplanationException.of(ExplanationError.SCAN_NOT_COMPLETED));
        }
        ScanResult result = scans.result(scanId);
        List<UUID> ruleIds = result.outcomes().stream().map(o -> o.ruleId()).toList();
        Optional<EvidenceBundle> bundle = bundles.find(scan.pinned().catalog(), EvidenceBundle.ruleSetHashOf(ruleIds));
        ExplanationInput input = ExplanationInputs.build(result, bundle);
        String inputJson = codec.encodeInput(input);
        ExplanationKey key = new ExplanationKey(scanId, result.contentHash(),
                ContentHash.of(inputJson.getBytes(StandardCharsets.UTF_8)), promptVersion, modelId);

        Instant now = clock.instant();
        Optional<Outcome> stored = stored(key, now);
        if (stored.isPresent()) {
            return stored.get();
        }
        int estimate = ExplanationLimits.estimateInputTokens(
                PromptTemplates.render(promptVersion, inputJson).instructions(), inputJson);
        YearMonth month = YearMonth.from(now.atZone(ZoneOffset.UTC));
        Reservation reservation = store.withUsageLock(month, now, lease, limits.callMaxTokens(),
                limits.callMaxCostMicros(cost), window -> {
                    Optional<ExplanationError> refusal = limits.refusal(window.usage(now), estimate, cost);
                    if (refusal.isPresent()) {
                        return new Reservation(refusal, Optional.empty());
                    }
                    return new Reservation(Optional.empty(), window.reserve(key, now));
                });
        if (reservation.refusal().isPresent()) {
            throw refused(refusalFor(reservation.refusal().get(), now));
        }
        if (reservation.explanationId().isEmpty()) {
            // Another request took the key between the read and the reserve.
            return stored(key, clock.instant())
                    .orElseThrow(() -> refused(ExplanationException.of(ExplanationError.EXPLANATION_IN_PROGRESS)));
        }
        return call(reservation.explanationId().get(), key, input, inputJson, estimate, month, now);
    }

    public StoredExplanation current(UUID scanId) {
        scans.status(scanId);
        return store.latestSucceeded(scanId, promptVersion, modelId)
                .orElseThrow(() -> ExplanationException.of(ExplanationError.EXPLANATION_NOT_FOUND));
    }

    /** A SUCCEEDED row answers; an IN_PROGRESS row inside its lease refuses; a lapsed one is left for the lock. */
    private Optional<Outcome> stored(ExplanationKey key, Instant now) {
        Optional<StoredExplanation> live = store.live(key);
        if (live.isEmpty()) {
            return Optional.empty();
        }
        StoredExplanation row = live.get();
        if (row.status() == ExplanationStatus.SUCCEEDED) {
            telemetry.request("cached", "none");
            return Optional.of(new Outcome(row, false));
        }
        if (row.status() == ExplanationStatus.IN_PROGRESS && row.createdAt().plus(lease).isAfter(now)) {
            throw refused(ExplanationException.of(ExplanationError.EXPLANATION_IN_PROGRESS));
        }
        return Optional.empty();
    }

    private Outcome call(UUID explanationId, ExplanationKey key, ExplanationInput input, String inputJson,
            int estimate, YearMonth month, Instant createdAt) {
        long startNanos = System.nanoTime();
        ModelRequest request = new ModelRequest(promptVersion, modelId, inputJson, limits.maxOutputTokens());
        ModelResponse response;
        try {
            response = gateway.invoke(request);
        } catch (ModelCallException e) {
            // The call spent its input and stored nothing. No message is read.
            settleFailed(explanationId, month, estimate, startNanos);
            telemetry.request("failed", "model_unavailable");
            throw ExplanationException.of(ExplanationError.MODEL_UNAVAILABLE);
        } catch (RuntimeException e) {
            // A bug, not a model outage: end the row so it is not left IN_PROGRESS, then let it surface as a 500.
            settleFailed(explanationId, month, estimate, startNanos);
            telemetry.request("failed", "unexpected");
            throw e;
        }
        ExplanationGate.GateResult gate = ExplanationGate.check(input, response.outputJson(), codec);
        if (gate.explanation().isPresent()) {
            if (!settle(explanationId, month, ExplanationStatus.SUCCEEDED, Optional.empty(),
                    Optional.of(response.outputJson()), response, startNanos)) {
                throw leaseLapsed();
            }
            telemetry.request("created", "none");
            return new Outcome(new StoredExplanation(explanationId, key, ExplanationStatus.SUCCEEDED,
                    Optional.empty(), gate.explanation(), createdAt), true);
        }
        GateFinding finding = gate.finding().orElseThrow();
        if (!settle(explanationId, month, ExplanationStatus.REJECTED, Optional.of(finding), Optional.empty(), response,
                startNanos)) {
            throw leaseLapsed();
        }
        telemetry.request("rejected", finding.name().toLowerCase(Locale.ROOT));
        throw ExplanationException.rejected(finding);
    }

    private void settleFailed(UUID explanationId, YearMonth month, int estimate, long startNanos) {
        settle(explanationId, month, ExplanationStatus.FAILED, Optional.of(GateFinding.MODEL_ERROR), Optional.empty(),
                new ModelResponse("", estimate, 0), startNanos);
    }

    /** The row was already ended as lapsed by another request: the answer is dropped and this one is a 503. */
    private ExplanationException leaseLapsed() {
        telemetry.request("failed", "lease_lapsed");
        return ExplanationException.of(ExplanationError.MODEL_UNAVAILABLE);
    }

    /**
     * Charges the spend, then ends the row; false when the row had already lapsed and was ended by another request. The charge goes first so that a failure between the two can only leave
     * the row IN_PROGRESS, where it lapses and is charged the call maximum: usage is never undercounted.
     */
    private boolean settle(UUID explanationId, YearMonth month, ExplanationStatus status, Optional<GateFinding> finding,
            Optional<String> bodyJson, ModelResponse usage, long startNanos) {
        long tokens = (long) usage.inputTokens() + usage.billableOutputTokens();
        long micros = cost.costMicros(usage.inputTokens(), usage.billableOutputTokens());
        long latencyMs = Math.max(0, (System.nanoTime() - startNanos) / 1_000_000);
        store.addUsage(month, tokens, micros);
        boolean finished = store.finish(explanationId, status, finding, bodyJson, usage, micros, latencyMs,
                clock.instant());
        telemetry.tokens(usage.inputTokens(), usage.outputTokens(), usage.thinkingTokens());
        telemetry.costMicros(micros);
        return finished;
    }

    private ExplanationException refusalFor(ExplanationError error, Instant now) {
        switch (error) {
            case EXPLANATION_CONCURRENCY_LIMITED:
                return ExplanationException.retryAfter(error, CONCURRENCY_RETRY_AFTER);
            case EXPLANATION_RATE_LIMITED:
                return ExplanationException.retryAfter(error, RATE_RETRY_AFTER);
            case EXPLANATION_BUDGET_EXCEEDED:
                return ExplanationException.retryAfter(error, untilNextMonth(now));
            default:
                return ExplanationException.of(error);
        }
    }

    /** Whole seconds to the first instant of the next UTC month, rounded up, at least one. */
    static Duration untilNextMonth(Instant now) {
        Instant next = YearMonth.from(now.atZone(ZoneOffset.UTC)).plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC)
                .toInstant();
        long millis = Duration.between(now, next).toMillis();
        return Duration.ofSeconds(Math.max(1, (millis + 999) / 1000));
    }

    private ExplanationException refused(ExplanationException e) {
        telemetry.request("refused", e.error().name().toLowerCase(Locale.ROOT));
        return e;
    }
}
