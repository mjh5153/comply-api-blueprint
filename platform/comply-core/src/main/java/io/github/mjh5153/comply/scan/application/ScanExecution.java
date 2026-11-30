package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityMapper;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.rules.domain.PredicateEvaluator;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.rules.domain.ScopeSelection;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanCostPolicy;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScanMeasurement;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Runs one delivered scan.requested message inside the message's tenant (the caller binds it). Every state change is
 * one compare-and-set on the scan's version, so a redelivery, a takeover or a cancel that lands mid-run is observed
 * at the next write rather than overwritten. The stored result is a pure function of the pinned inputs, so a stage
 * entered by resume or takeover recomputes what it needs and reproduces the same result (TEST-03, SCAN-16).
 */
@Implements({"FR-11", "SCAN-06", "SCAN-15", "SCAN-16", "SCAN-19", "NFR-04", "INV-16", "TEST-07", "TEST-08", "REL-06", "NG-03", "FR-14"})
public final class ScanExecution {
    private static final String INTERNAL = "INTERNAL";
    /** Passes over one scan in one delivery: the first, and reruns after a compare-and-set lost to another writer. */
    private static final int RUN_ATTEMPTS = 3;

    private final ScanRepository scans;
    private final ScanResultRepository results;
    private final ContextRepository contexts;
    private final ScopeRepository scopes;
    private final PublishedRulesetReader reader;
    private final EvidenceAssembler evidence;
    private final ScanTelemetry telemetry;
    private final ScanSettings settings;
    private final ScanCostPolicy cost;
    private final Clock clock;

    public ScanExecution(ScanRepository scans, ScanResultRepository results, ContextRepository contexts,
                         ScopeRepository scopes, PublishedRulesetReader reader, EvidenceAssembler evidence,
                         ScanTelemetry telemetry, ScanSettings settings, ScanCostPolicy cost, Clock clock) {
        this.scans = Objects.requireNonNull(scans, "scans");
        this.results = Objects.requireNonNull(results, "results");
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.reader = Objects.requireNonNull(reader, "reader");
        this.evidence = Objects.requireNonNull(evidence, "evidence");
        this.telemetry = Objects.requireNonNull(telemetry, "telemetry");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.cost = Objects.requireNonNull(cost, "cost");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Never throws: every failure is mapped to the outcome that makes Pub/Sub retry, or stop. */
    public DeliveryOutcome handle(ScanRequested message) {
        return handle(message, 1);
    }

    /** As {@link #handle(ScanRequested)}; {@code deliveryAttempt} is the Pub/Sub attempt, from 1 (FR-14 retries). */
    public DeliveryOutcome handle(ScanRequested message, int deliveryAttempt) {
        Run run = null;
        try {
            Optional<Scan> found = scans.find(message.scanId());
            if (found.isEmpty()) {
                return DeliveryOutcome.STALE;
            }
            if (!found.get().fingerprint().equals(message.fingerprint())) {
                return DeliveryOutcome.POISON;
            }
            run = new Run(found.get(), deliveryAttempt);
            return run.execute();
        } catch (RuntimeException e) {
            return failed(run, message, deliveryAttempt, e);
        }
    }

    private DeliveryOutcome failed(Run run, ScanRequested message, int deliveryAttempt, RuntimeException e) {
        if (e instanceof TransientFailure transientFailure) {
            return retryable(run, message, transientFailure.code(), deliveryAttempt, e);
        }
        if (e instanceof ScanException refusal && isPermanent(refusal.error()) && run != null) {
            boolean recorded;
            try {
                recorded = write(run.scan.failPermanent(refusal.error().code(), clock.instant()),
                        run.scan.version(), deliveryAttempt);
            } catch (RuntimeException writeFailed) {
                // The failure could not be recorded: let the delivery be retried so it is recorded next time.
                return DeliveryOutcome.TRANSIENT;
            }
            if (!recorded) {
                // Lost the compare-and-set (a cancel or another delivery got there first): look again. A scan that
                // can still run is redelivered, so the failure is judged on the next delivery.
                DeliveryOutcome observed = run.lost();
                return observed != null ? observed : DeliveryOutcome.TRANSIENT;
            }
            telemetry.scanFailed(message.scanId(), refusal.error().code(), name(e));
            return DeliveryOutcome.PERMANENT;
        }
        return retryable(run, message, INTERNAL, deliveryAttempt, e);
    }

    private DeliveryOutcome retryable(Run run, ScanRequested message, String code, int deliveryAttempt,
                                      RuntimeException e) {
        telemetry.scanFailed(message.scanId(), code, name(e));
        if (run != null) {
            try {
                // Best effort: a lost compare-and-set or a failing write leaves the scan where it was.
                write(run.scan.failRetryable(code, clock.instant()), run.scan.version(), deliveryAttempt);
            } catch (RuntimeException ignored) {
                // The redelivery observes whatever state the scan is in.
            }
        }
        return DeliveryOutcome.TRANSIENT;
    }

    /** The only writer of scan status here; measures a terminal move this delivery made (FR-14). */
    private boolean write(Scan next, long expectedVersion, int deliveryAttempt) {
        if (!scans.update(next, expectedVersion)) {
            return false;
        }
        if (next.status().terminal()) {
            measure(next, deliveryAttempt);
        }
        return true;
    }

    private void measure(Scan terminal, int deliveryAttempt) {
        try {
            Optional<Instant> published = reader.catalogPublishedAt(terminal.pinned().catalog());
            telemetry.terminal(ScanMeasurement.of(terminal, clock.instant(), deliveryAttempt, published, 0, cost));
        } catch (RuntimeException e) {
            // Measurement never changes the outcome of a delivery; it is signalled by class name only (OBS-03).
            try {
                telemetry.measurementFailed(name(e));
            } catch (RuntimeException ignored) {
                // Signalling is best effort too.
            }
        }
    }

    private static boolean isPermanent(ScanError error) {
        return error == ScanError.SCAN_RULE_INVALID || error == ScanError.PINNED_VERSION_MISSING;
    }

    private static String name(RuntimeException e) {
        return e.getClass().getSimpleName();
    }

    /** One delivery's progress over one scan. */
    private final class Run {
        private Scan scan;
        private List<PublishedRule> rules;
        private List<RuleOutcome> outcomes;
        private EvidenceBundle bundle;
        private boolean resultCounted;
        /** Set by {@link #lost()} when the scan can still run, so a caller that has no outcome to return can tell. */
        private boolean rerun;

        private final int deliveryAttempt;

        Run(Scan scan, int deliveryAttempt) {
            this.scan = scan;
            this.deliveryAttempt = deliveryAttempt;
        }

        /**
         * Runs the delivery, again from the freshly read scan when a compare-and-set is lost to a writer that did not
         * take the scan (for example the relay marking it QUEUED), up to {@link #RUN_ATTEMPTS} times in all. A scan
         * that can still run after that is answered TRANSIENT so Pub/Sub redelivers it instead of dropping it.
         */
        DeliveryOutcome execute() {
            for (int attempt = 0; attempt < RUN_ATTEMPTS; attempt++) {
                DeliveryOutcome outcome = runOnce();
                if (outcome != null) {
                    return outcome;
                }
            }
            return DeliveryOutcome.TRANSIENT;
        }

        /** One pass over the current scan; null when a write was lost and the scan can still run. */
        private DeliveryOutcome runOnce() {
            rerun = false;
            Instant now = clock.instant();
            if (scan.expiredAt(now, settings.expiry())) {
                return advance(scan.moveTo(ScanState.EXPIRED, now)) ? DeliveryOutcome.EXPIRED : lost();
            }
            if (scan.abandonedAt(now, settings.expiry(), settings.stageLease())) {
                // No worker holds it any more: expire it through FAILED_RETRYABLE rather than take it over.
                boolean expired = advance(scan.moveTo(ScanState.FAILED_RETRYABLE, now))
                        && advance(scan.moveTo(ScanState.EXPIRED, now));
                return expired ? DeliveryOutcome.EXPIRED : lost();
            }
            if (scan.status().terminal()) {
                return DeliveryOutcome.DUPLICATE;
            }
            if (scan.status() == ScanState.CANCEL_REQUESTED) {
                return advance(scan.moveTo(ScanState.CANCELLED, now)) ? DeliveryOutcome.CANCELLED : lost();
            }
            DeliveryOutcome refused = enterWork(now);
            if (refused != null || rerun) {
                return refused;
            }
            while (scan.status() != ScanState.COMPLETED) {
                if (!runStage()) {
                    return lost();
                }
            }
            return DeliveryOutcome.PROCESSED;
        }

        /** Moves the scan to a working state, or names the outcome that ends this delivery. */
        private DeliveryOutcome enterWork(Instant now) {
            if (scan.status() == ScanState.FAILED_RETRYABLE) {
                if (!advance(scan.moveTo(scan.resumeStatus(), now))) {
                    return lost();
                }
            } else if (scan.status().working()) {
                if (!scan.leaseExpired(now, settings.stageLease())) {
                    return DeliveryOutcome.LEASE_HELD;
                }
                if (!advance(scan.takeOver(now))) {
                    return lost();
                }
            }
            if (scan.status() == ScanState.ACCEPTED && !advance(scan.moveTo(ScanState.QUEUED, now))) {
                return lost();
            }
            if (scan.status() == ScanState.QUEUED && !advance(scan.moveTo(ScanState.EVALUATING, now))) {
                return lost();
            }
            return null;
        }

        /** Runs the stage the scan is in and moves it on; false when the compare-and-set lost. */
        private boolean runStage() {
            ScanState stage = scan.status();
            long started = System.nanoTime();
            boolean moved;
            switch (stage) {
                case EVALUATING:
                    evaluate();
                    moved = advance(scan.moveTo(ScanState.RETRIEVING_EVIDENCE, clock.instant()));
                    break;
                case RETRIEVING_EVIDENCE:
                    retrieveEvidence();
                    moved = advance(scan.moveTo(ScanState.PERSISTING, clock.instant()));
                    break;
                case EXPLAINING:
                    // Explanations arrive with a later phase (decision 17); a scan resumed here goes straight on.
                    moved = advance(scan.moveTo(ScanState.PERSISTING, clock.instant()));
                    break;
                case PERSISTING:
                    persist();
                    moved = advance(scan.moveTo(ScanState.COMPLETED, clock.instant()));
                    break;
                default:
                    throw new IllegalStateException("scan is not in a working stage");
            }
            if (moved) {
                telemetry.stage(stage.name(), Duration.ofNanos(System.nanoTime() - started));
            }
            return moved;
        }

        private void evaluate() {
            if (outcomes != null) {
                return;
            }
            if (!reader.catalogExists(scan.pinned().catalog())) {
                throw new ScanException(ScanError.PINNED_VERSION_MISSING);
            }
            List<PublishedRule> published = reader.rules(scan.pinned().ruleset());
            OperatingContextVersion context = contexts.find(scan.contextVersionId())
                    .orElseThrow(() -> new ScanException(ScanError.PINNED_VERSION_MISSING));
            AssessmentScopeVersion scope = scopes.find(scan.scopeVersionId())
                    .orElseThrow(() -> new ScanException(ScanError.PINNED_VERSION_MISSING));
            Map<String, FactValue> facts = context.facts();
            ScopeSelection selection = scope.selection();
            Set<String> provisional = reader.provisionalFacts();
            Instant evaluatedAt = clock.instant();
            List<RuleOutcome> mapped = new ArrayList<>(published.size());
            for (PublishedRule rule : published) {
                mapped.add(ApplicabilityMapper.map(rule, facts, selection, provisional, evaluatedAt));
            }
            rules = published;
            outcomes = mapped;
        }

        private void retrieveEvidence() {
            evaluate();
            if (bundle == null) {
                bundle = evidence.assemble(scan.pinned().catalog(), rules);
            }
        }

        private void persist() {
            retrieveEvidence();
            Instant now = clock.instant();
            ScanResult result = new ScanResult(scan.tenantId(), scan.scanId(), outcomes,
                    ScanResult.contentHashOf(outcomes), bundle.bundleHash(), PredicateEvaluator.ENGINE_VERSION, now);
            results.insert(result);
            if (!resultCounted) {
                resultCounted = true;
                telemetry.results(result);
            }
        }

        /** One compare-and-set; the run continues from the stored copy only when it won. */
        private boolean advance(Scan next) {
            if (!write(next, scan.version(), deliveryAttempt)) {
                return false;
            }
            scan = next;
            return true;
        }

        /**
         * A lost compare-and-set: look again. A missing or terminal scan, and a working scan whose lease another
         * delivery holds, is that delivery's to finish (DUPLICATE). A cancel request is honoured. Otherwise the scan
         * can still run: the fresh copy replaces this run's scan and null asks the caller to run again.
         */
        private DeliveryOutcome lost() {
            Optional<Scan> current = scans.find(scan.scanId());
            if (current.isEmpty() || current.get().status().terminal()) {
                return DeliveryOutcome.DUPLICATE;
            }
            if (current.get().status() == ScanState.CANCEL_REQUESTED) {
                Scan cancelled = current.get().moveTo(ScanState.CANCELLED, clock.instant());
                return write(cancelled, current.get().version(), deliveryAttempt)
                        ? DeliveryOutcome.CANCELLED : DeliveryOutcome.DUPLICATE;
            }
            boolean held = current.get().status().working()
                    && !current.get().leaseExpired(clock.instant(), settings.stageLease());
            if (held) {
                return DeliveryOutcome.DUPLICATE;
            }
            scan = current.get();
            rerun = true;
            return null;
        }
    }
}
