package io.github.mjh5153.comply.scan.application;

import static io.github.mjh5153.comply.scan.application.ScanFakes.CATALOG;
import static io.github.mjh5153.comply.scan.application.ScanFakes.CLOCK;
import static io.github.mjh5153.comply.scan.application.ScanFakes.NOW;
import static io.github.mjh5153.comply.scan.application.ScanFakes.RULESET;
import static io.github.mjh5153.comply.scan.application.ScanFakes.TENANT_A;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.ApplicabilityStatus;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.rules.domain.RuleOutcome;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.domain.AssertionMethod;
import io.github.mjh5153.comply.scan.domain.AssertionSource;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.EvidenceBundle;
import io.github.mjh5153.comply.scan.domain.FactAssertion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.PinnedVersions;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.scan.domain.ScanCostPolicy;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.scan.domain.ScanMeasurement;
import io.github.mjh5153.comply.scan.domain.ScanOptions;
import io.github.mjh5153.comply.scan.domain.ScanRequested;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.scan.domain.ScanState;
import io.github.mjh5153.comply.scan.domain.TransientFailure;
import io.github.mjh5153.comply.scan.domain.VerificationStatus;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import io.github.mjh5153.comply.tenancy.domain.AuthenticatedPrincipal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"FR-11", "SCAN-19", "SCAN-16", "FR-14"})
class ScanExecutionTest {
    private static final Duration LEASE = Duration.ofMinutes(5);

    /** The pieces one delivery runs over; a fresh one per case so the cases cannot share rows. */
    private static final class Fixture {
        final ScanFakes.InMemoryScanRepository rows = new ScanFakes.InMemoryScanRepository();
        final RecordingScans scans = new RecordingScans(rows);
        final ScanFakes.InMemoryResultRepository results = new ScanFakes.InMemoryResultRepository();
        final ScanFakes.InMemoryContextRepository contexts = new ScanFakes.InMemoryContextRepository();
        final ScanFakes.InMemoryScopeRepository scopes = new ScanFakes.InMemoryScopeRepository();
        final ScanFakes.FakeRulesetReader base = new ScanFakes.FakeRulesetReader();
        final BodyReader reader = new BodyReader(base);
        final MemoryStore store = new MemoryStore();
        final RecordingExecutionTelemetry telemetry = new RecordingExecutionTelemetry();
        final ScanExecution execution;
        final UUID contextId = UUID.randomUUID();
        final UUID scopeId = UUID.randomUUID();
        final List<PublishedRule> rules = new ArrayList<>();

        Fixture() {
            base.rules.clear();
            // Three rules: one APPLICABLE through its first branch, one that needs a fact nobody gave, and one
            // outside the scope's prefixes.
            rule("hipaa:164.104", new Predicate.Any(List.of(
                    new Predicate.FactEquals("hipaa.covered_entity", Boolean.TRUE),
                    new Predicate.FactEquals("hipaa.business_associate", Boolean.TRUE))));
            rule("hipaa:164.105", new Predicate.FactEquals("hipaa.workforce_size", new java.math.BigDecimal("5")));
            rule("nist:ac-1", new Predicate.FactEquals("hipaa.covered_entity", Boolean.TRUE));
            asTenantA(() -> {
                List<FactAssertion> assertions = List.of(
                        assertion("hipaa.covered_entity", Boolean.TRUE),
                        assertion("hipaa.business_associate", Boolean.FALSE));
                contexts.insert(new OperatingContextVersion(TENANT_A, contextId, null, assertions,
                        OperatingContextVersion.hashOf(assertions), NOW));
                List<String> included = List.of("hipaa");
                scopes.insert(new AssessmentScopeVersion(TENANT_A, scopeId, contextId, null, included, List.of(),
                        List.of(), AssessmentScopeVersion.hashOf(included, List.of(), List.of()), NOW));
                return null;
            });
            execution = new ScanExecution(scans, results, contexts, scopes, reader,
                    new EvidenceAssembler(reader, store, CLOCK), telemetry, ScanFakes.settings(Set.of()),
                    new ScanCostPolicy(new CostModel(300, 2500, 30), 5000), CLOCK);
        }

        private void rule(String locator, Predicate predicate) {
            base.addRule(locator, predicate);
            rules.add(base.rules.get(base.rules.size() - 1));
            reader.bodies.put(locator, "{\"unit\": \"" + locator + "\"}");
        }

        private static FactAssertion assertion(String factId, Object value) {
            return new FactAssertion(factId, 1, "acme-corp", FactValue.known(value), AssertionSource.ORGANIZATION,
                    AssertionMethod.DECLARED, NOW.minus(Duration.ofDays(1)), NOW, VerificationStatus.UNVERIFIED, null,
                    null, false);
        }

        /** A scan pinned to this fixture's inputs, walked to {@code state} through the legal moves. */
        Scan scanIn(ScanState state, Instant acceptedAt, Instant changedAt) {
            Scan scan = Scan.accepted(TENANT_A, UUID.randomUUID(), contextId, scopeId,
                    new PinnedVersions(CATALOG, RULESET, "engine/1", null, null, null), ScanFakes.hash("fingerprint"),
                    ScanOptions.none().hash(), acceptedAt);
            List<ScanState> path = switch (state) {
                case ACCEPTED -> List.of();
                case QUEUED -> List.of(ScanState.QUEUED);
                case EVALUATING -> List.of(ScanState.QUEUED, ScanState.EVALUATING);
                case COMPLETED -> List.of(ScanState.QUEUED, ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE,
                        ScanState.PERSISTING, ScanState.COMPLETED);
                case CANCEL_REQUESTED -> List.of(ScanState.QUEUED, ScanState.CANCEL_REQUESTED);
                case CANCELLED -> List.of(ScanState.QUEUED, ScanState.CANCEL_REQUESTED, ScanState.CANCELLED);
                case EXPIRED -> List.of(ScanState.EXPIRED);
                default -> throw new IllegalArgumentException("use failedPermanent or failedRetryable");
            };
            for (int i = 0; i < path.size(); i++) {
                scan = scan.moveTo(path.get(i), i == path.size() - 1 ? changedAt : acceptedAt);
            }
            return store(scan);
        }

        Scan failedPermanent() {
            Scan scan = scanIn(ScanState.EVALUATING, NOW.minusSeconds(60), NOW.minusSeconds(30));
            return store(scan.failPermanent("PINNED_VERSION_MISSING", NOW.minusSeconds(20)));
        }

        Scan failedRetryable(ScanState from) {
            Scan scan = scanIn(ScanState.EVALUATING, NOW.minusSeconds(60), NOW.minusSeconds(30));
            if (from == ScanState.RETRIEVING_EVIDENCE) {
                scan = scan.moveTo(ScanState.RETRIEVING_EVIDENCE, NOW.minusSeconds(25));
            }
            return store(scan.failRetryable("DB_UNAVAILABLE", NOW.minusSeconds(20)));
        }

        private Scan store(Scan scan) {
            rows.rows.put(scan.scanId(), scan);
            return scan;
        }

        ScanRequested messageFor(Scan scan) {
            return new ScanRequested(1, scan.scanId(), TENANT_A, scan.fingerprint());
        }

        DeliveryOutcome deliver(ScanRequested message) {
            return asTenantA(() -> execution.handle(message));
        }

        Scan stored(Scan scan) {
            return rows.rows.get(scan.scanId());
        }
    }

    private static <T> T asTenantA(Supplier<T> work) {
        return TenantContext.callAs(new AuthenticatedPrincipal(TENANT_A, "scan-worker", Set.of()), work);
    }

    @Test
    @Tag("FR-11")
    @Tag("SCAN-19")
    void FR11_SCAN19_resultsKeepMatchedMissingFactsEvidenceAndTraces() {
        Fixture f = new Fixture();
        Scan scan = f.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));

        DeliveryOutcome outcome = f.deliver(f.messageFor(scan));

        assertThat(outcome).isEqualTo(DeliveryOutcome.PROCESSED);
        ScanResult result = f.results.rows.get(scan.scanId());
        assertThat(result).isNotNull();
        assertThat(result.outcomes()).hasSize(3);
        Map<String, RuleOutcome> byLocator = new HashMap<>();
        for (RuleOutcome o : result.outcomes()) {
            byLocator.put(o.locators().get(0), o);
            assertThat(o.trace().path()).isNotBlank();
            assertThat(o.locators().get(0)).isNotBlank();
            assertThat(o.evaluatedAt()).isEqualTo(NOW);
        }
        RuleOutcome applicable = byLocator.get("hipaa:164.104");
        assertThat(applicable.status()).isEqualTo(ApplicabilityStatus.APPLICABLE);
        assertThat(applicable.matched()).containsExactly("$.of[0]");
        assertThat(applicable.unmatched()).containsExactly("$.of[1]");
        assertThat(applicable.factsUsed()).containsExactly("hipaa.business_associate", "hipaa.covered_entity");
        assertThat(applicable.missingFacts()).isEmpty();
        assertThat(applicable.trace().children()).hasSize(2);
        RuleOutcome needsMore = byLocator.get("hipaa:164.105");
        assertThat(needsMore.status()).isEqualTo(ApplicabilityStatus.REQUIRES_MORE_INFORMATION);
        assertThat(needsMore.missingFacts()).containsExactly("hipaa.workforce_size");
        assertThat(needsMore.factsUsed()).containsExactly("hipaa.workforce_size");
        RuleOutcome outOfScope = byLocator.get("nist:ac-1");
        assertThat(outOfScope.status()).isEqualTo(ApplicabilityStatus.OUT_OF_SCOPE);
        assertThat(outOfScope.missingFacts()).isEmpty();
        assertThat(result.outcomes().stream().filter(o -> !o.missingFacts().isEmpty()).toList())
                .containsExactly(needsMore);
        assertThat(byLocator.keySet()).containsExactlyInAnyOrder("hipaa:164.104", "hipaa:164.105", "nist:ac-1");

        assertThat(result.counts().values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(3);
        assertThat(result.counts()).containsEntry(ApplicabilityStatus.APPLICABLE, 1)
                .containsEntry(ApplicabilityStatus.REQUIRES_MORE_INFORMATION, 1)
                .containsEntry(ApplicabilityStatus.OUT_OF_SCOPE, 1);
        EvidenceBundle bundle = f.store.rows.values().iterator().next();
        assertThat(f.store.rows).hasSize(1);
        assertThat(result.evidenceBundleHash()).isEqualTo(bundle.bundleHash());
        assertThat(bundle.bodies().keySet()).containsExactly("hipaa:164.104", "hipaa:164.105", "nist:ac-1");
        assertThat(result.contentHash()).isEqualTo(ScanResult.contentHashOf(result.outcomes()));
        assertThat(result.engineVersion()).isEqualTo("engine/1");
        assertThat(result.evaluatedAt()).isEqualTo(NOW);

        assertThat(f.stored(scan).status()).isEqualTo(ScanState.COMPLETED);
        assertThat(f.scans.moves).containsExactly(ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE,
                ScanState.PERSISTING, ScanState.COMPLETED);
        assertThat(f.scans.versions).containsExactly(2L, 3L, 4L, 5L);
        assertThat(f.telemetry.stages).containsExactly("EVALUATING", "RETRIEVING_EVIDENCE", "PERSISTING");
        assertThat(f.telemetry.results).containsExactly(scan.scanId());
        assertThat(f.telemetry.failures).isEmpty();
    }

    @Test
    @Tag("SCAN-16")
    void SCAN16_aRedeliveryObservesTheCurrentStateAndResumesOrExits() {
        // Absent scan: stale.
        Fixture absent = new Fixture();
        Scan ghost = absent.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        absent.rows.rows.clear();
        assertThat(absent.deliver(absent.messageFor(ghost))).isEqualTo(DeliveryOutcome.STALE);
        assertThat(absent.scans.moves).isEmpty();

        // A fingerprint that is not the scan's: poison, nothing written.
        Fixture mismatch = new Fixture();
        Scan queued = mismatch.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        ScanRequested wrong = new ScanRequested(1, queued.scanId(), TENANT_A, ScanFakes.hash("another"));
        assertThat(mismatch.deliver(wrong)).isEqualTo(DeliveryOutcome.POISON);
        assertThat(mismatch.scans.moves).isEmpty();
        assertThat(mismatch.stored(queued)).isEqualTo(queued);

        // Terminal scans: duplicate, no write.
        Fixture completed = new Fixture();
        Scan done = completed.scanIn(ScanState.COMPLETED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(completed.deliver(completed.messageFor(done))).isEqualTo(DeliveryOutcome.DUPLICATE);
        assertThat(completed.scans.moves).isEmpty();
        assertThat(completed.results.rows).isEmpty();
        Fixture cancelled = new Fixture();
        Scan gone = cancelled.scanIn(ScanState.CANCELLED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(cancelled.deliver(cancelled.messageFor(gone))).isEqualTo(DeliveryOutcome.DUPLICATE);
        assertThat(cancelled.scans.moves).isEmpty();
        Fixture failed = new Fixture();
        Scan dead = failed.failedPermanent();
        assertThat(failed.deliver(failed.messageFor(dead))).isEqualTo(DeliveryOutcome.DUPLICATE);
        assertThat(failed.scans.moves).isEmpty();
        assertThat(failed.stored(dead)).isEqualTo(dead);
        Fixture expired = new Fixture();
        Scan lapsed = expired.scanIn(ScanState.EXPIRED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(expired.deliver(expired.messageFor(lapsed))).isEqualTo(DeliveryOutcome.DUPLICATE);
        assertThat(expired.scans.moves).isEmpty();

        // CANCEL_REQUESTED: finish the cancellation, compute nothing.
        Fixture requested = new Fixture();
        Scan asked = requested.scanIn(ScanState.CANCEL_REQUESTED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(requested.deliver(requested.messageFor(asked))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(requested.stored(asked).status()).isEqualTo(ScanState.CANCELLED);
        assertThat(requested.scans.moves).containsExactly(ScanState.CANCELLED);
        assertThat(requested.results.rows).isEmpty();
        assertThat(requested.reader.ruleReads).isZero();

        // ACCEPTED, QUEUED and FAILED_RETRYABLE resume and complete.
        Fixture accepted = new Fixture();
        Scan fresh = accepted.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));
        assertThat(accepted.deliver(accepted.messageFor(fresh))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(accepted.scans.moves).containsExactly(ScanState.QUEUED, ScanState.EVALUATING,
                ScanState.RETRIEVING_EVIDENCE, ScanState.PERSISTING, ScanState.COMPLETED);
        Fixture waiting = new Fixture();
        Scan inQueue = waiting.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(waiting.deliver(waiting.messageFor(inQueue))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(waiting.stored(inQueue).status()).isEqualTo(ScanState.COMPLETED);
        Fixture retry = new Fixture();
        Scan retrying = retry.failedRetryable(ScanState.RETRIEVING_EVIDENCE);
        assertThat(retrying.resumeStatus()).isEqualTo(ScanState.RETRIEVING_EVIDENCE);
        assertThat(retry.deliver(retry.messageFor(retrying))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(retry.scans.moves).containsExactly(ScanState.RETRIEVING_EVIDENCE, ScanState.PERSISTING,
                ScanState.COMPLETED);
        assertThat(retry.stored(retrying).status()).isEqualTo(ScanState.COMPLETED);
        assertThat(retry.results.rows).hasSize(1);
        assertThat(retry.results.rows.get(retrying.scanId()).outcomes()).hasSize(3);

        // A held stage lease: another worker owns it, retry later with no write.
        Fixture held = new Fixture();
        Scan busy = held.scanIn(ScanState.EVALUATING, NOW.minusSeconds(60), NOW.minus(LEASE).plusSeconds(30));
        assertThat(busy.leaseExpired(NOW, LEASE)).isFalse();
        assertThat(held.deliver(held.messageFor(busy))).isEqualTo(DeliveryOutcome.LEASE_HELD);
        assertThat(held.scans.moves).isEmpty();
        assertThat(held.stored(busy)).isEqualTo(busy);

        // An expired lease: one takeover, then the scan completes.
        Fixture takeover = new Fixture();
        Scan abandoned = takeover.scanIn(ScanState.EVALUATING, NOW.minusSeconds(900), NOW.minus(LEASE).minusSeconds(1));
        assertThat(abandoned.leaseExpired(NOW, LEASE)).isTrue();
        assertThat(takeover.deliver(takeover.messageFor(abandoned))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(takeover.scans.moves).containsExactly(ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE,
                ScanState.PERSISTING, ScanState.COMPLETED);
        assertThat(takeover.scans.moves.stream().filter(s -> s == ScanState.EVALUATING).count()).isEqualTo(1);
        assertThat(takeover.stored(abandoned).status()).isEqualTo(ScanState.COMPLETED);

        // An ACCEPTED scan older than the expiry is expired, not run.
        Fixture old = new Fixture();
        Scan stale = old.scanIn(ScanState.ACCEPTED, NOW.minus(Duration.ofHours(2)), NOW.minus(Duration.ofHours(2)));
        assertThat(old.deliver(old.messageFor(stale))).isEqualTo(DeliveryOutcome.EXPIRED);
        assertThat(old.stored(stale).status()).isEqualTo(ScanState.EXPIRED);
        assertThat(old.results.rows).isEmpty();
        assertThat(old.reader.ruleReads).isZero();

        // A cancel that lands between EVALUATING and RETRIEVING_EVIDENCE ends the scan CANCELLED, with no result.
        Fixture race = new Fixture();
        Scan running = race.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        race.reader.whileReadingRules = () -> {
            Scan current = race.rows.rows.get(running.scanId());
            race.rows.rows.put(running.scanId(), current.moveTo(ScanState.CANCEL_REQUESTED, NOW));
        };
        assertThat(race.deliver(race.messageFor(running))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(race.stored(running).status()).isEqualTo(ScanState.CANCELLED);
        assertThat(race.results.rows).isEmpty();
        assertThat(race.store.rows).isEmpty();
        assertThat(race.scans.moves).containsExactly(ScanState.EVALUATING, ScanState.CANCELLED);

        // A transient failure from the reader: FAILED_RETRYABLE resuming at EVALUATING.
        Fixture flaky = new Fixture();
        Scan hit = flaky.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        flaky.reader.failRules = new TransientFailure("DB_UNAVAILABLE");
        assertThat(flaky.deliver(flaky.messageFor(hit))).isEqualTo(DeliveryOutcome.TRANSIENT);
        Scan retryable = flaky.stored(hit);
        assertThat(retryable.status()).isEqualTo(ScanState.FAILED_RETRYABLE);
        assertThat(retryable.resumeStatus()).isEqualTo(ScanState.EVALUATING);
        assertThat(retryable.failureCode()).isEqualTo("DB_UNAVAILABLE");
        assertThat(flaky.results.rows).isEmpty();
        assertThat(flaky.telemetry.failures).containsExactly(hit.scanId() + ":DB_UNAVAILABLE:TransientFailure");
        // The same message after the dependency is back resumes and completes.
        flaky.reader.failRules = null;
        assertThat(flaky.deliver(flaky.messageFor(hit))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(flaky.stored(hit).status()).isEqualTo(ScanState.COMPLETED);

        // Any other runtime failure is retryable under the code INTERNAL, named by class only.
        Fixture broken = new Fixture();
        Scan crashed = broken.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        broken.reader.failRules = new IllegalStateException("secret detail that must not travel");
        assertThat(broken.deliver(broken.messageFor(crashed))).isEqualTo(DeliveryOutcome.TRANSIENT);
        assertThat(broken.stored(crashed).failureCode()).isEqualTo("INTERNAL");
        assertThat(broken.telemetry.failures).containsExactly(crashed.scanId() + ":INTERNAL:IllegalStateException");

        // A pinned catalog version that is gone is permanent.
        Fixture missing = new Fixture();
        Scan lost = missing.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        missing.reader.catalogPresent = false;
        assertThat(missing.deliver(missing.messageFor(lost))).isEqualTo(DeliveryOutcome.PERMANENT);
        Scan permanent = missing.stored(lost);
        assertThat(permanent.status()).isEqualTo(ScanState.FAILED_PERMANENT);
        assertThat(permanent.failureCode()).isEqualTo(ScanError.PINNED_VERSION_MISSING.code());
        assertThat(missing.results.rows).isEmpty();
        assertThat(missing.telemetry.failures)
                .containsExactly(lost.scanId() + ":PINNED_VERSION_MISSING:ScanException");

        // A rule the evaluator cannot read is permanent as well.
        Fixture invalid = new Fixture();
        Scan bad = invalid.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        invalid.reader.failRules = new ScanException(ScanError.SCAN_RULE_INVALID);
        assertThat(invalid.deliver(invalid.messageFor(bad))).isEqualTo(DeliveryOutcome.PERMANENT);
        assertThat(invalid.stored(bad).failureCode()).isEqualTo("SCAN_RULE_INVALID");

        // The delivery outcomes carry their HTTP status and metric tag.
        assertThat(DeliveryOutcome.PROCESSED.status()).isEqualTo(204);
        assertThat(DeliveryOutcome.LEASE_HELD.status()).isEqualTo(503);
        assertThat(DeliveryOutcome.LEASE_HELD.metricTag()).isEqualTo("duplicate");
        assertThat(DeliveryOutcome.POISON.status()).isEqualTo(400);
        assertThat(DeliveryOutcome.TRANSIENT.status()).isEqualTo(503);
        assertThat(DeliveryOutcome.PERMANENT.status()).isEqualTo(204);
    }

    @Test
    @Tag("SCAN-06")
    @Tag("SCAN-16")
    void SCAN06_SCAN16_aCancelThatBeatsThePermanentFailureWriteEndsCancelled() {
        // The pinned catalog is gone (a permanent failure), but a cancel lands after the move to EVALUATING and
        // before the FAILED_PERMANENT write: that write loses its compare-and-set, so the cancel is honoured.
        Fixture race = new Fixture();
        Scan queued = race.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        race.reader.catalogPresent = false;
        race.reader.whileCheckingCatalog = () -> {
            Scan current = race.rows.rows.get(queued.scanId());
            race.rows.rows.put(queued.scanId(), current.moveTo(ScanState.CANCEL_REQUESTED, NOW));
        };

        assertThat(race.deliver(race.messageFor(queued))).isEqualTo(DeliveryOutcome.CANCELLED);

        assertThat(race.stored(queued).status()).isEqualTo(ScanState.CANCELLED);
        assertThat(race.scans.moves).containsExactly(ScanState.EVALUATING, ScanState.CANCELLED);
        assertThat(race.results.rows).isEmpty();
        assertThat(race.telemetry.failures).as("a scan that was cancelled did not fail").isEmpty();

        // A transient failure whose write loses the same race is still answered TRANSIENT (best effort write).
        Fixture flaky = new Fixture();
        Scan hit = flaky.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        flaky.reader.failRules = new TransientFailure("DB_UNAVAILABLE");
        flaky.reader.whileReadingRules = () -> {
            Scan current = flaky.rows.rows.get(hit.scanId());
            flaky.rows.rows.put(hit.scanId(), current.moveTo(ScanState.CANCEL_REQUESTED, NOW));
        };
        assertThat(flaky.deliver(flaky.messageFor(hit))).isEqualTo(DeliveryOutcome.TRANSIENT);
        assertThat(flaky.stored(hit).status()).isEqualTo(ScanState.CANCEL_REQUESTED);
        assertThat(flaky.scans.moves).containsExactly(ScanState.EVALUATING);
    }

    @Test
    @Tag("SCAN-15")
    @Tag("SCAN-16")
    void SCAN15_SCAN16_aWorkingScanPastBothTheExpiryAndTheLeaseExpiresInsteadOfBeingTakenOver() {
        // Past the expiry and past the lease: no worker holds it any more, so it ends EXPIRED through FAILED_RETRYABLE.
        Fixture stale = new Fixture();
        Scan abandoned = stale.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)),
                NOW.minus(LEASE).minusSeconds(1));
        assertThat(stale.deliver(stale.messageFor(abandoned))).isEqualTo(DeliveryOutcome.EXPIRED);
        assertThat(stale.scans.moves).containsExactly(ScanState.FAILED_RETRYABLE, ScanState.EXPIRED);
        assertThat(stale.stored(abandoned).status()).isEqualTo(ScanState.EXPIRED);
        assertThat(stale.results.rows).isEmpty();
        assertThat(stale.reader.ruleReads).isZero();

        // Past the expiry but inside the lease: another worker may still be running it, so nothing is written.
        Fixture held = new Fixture();
        Scan running = held.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)),
                NOW.minus(LEASE).plusSeconds(30));
        assertThat(held.deliver(held.messageFor(running))).isEqualTo(DeliveryOutcome.LEASE_HELD);
        assertThat(held.scans.moves).isEmpty();
        assertThat(held.stored(running)).isEqualTo(running);

        // Inside the expiry but past the lease: taken over and completed, as before.
        Fixture takeover = new Fixture();
        Scan lapsed = takeover.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofMinutes(10)),
                NOW.minus(LEASE).minusSeconds(1));
        assertThat(takeover.deliver(takeover.messageFor(lapsed))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(takeover.stored(lapsed).status()).isEqualTo(ScanState.COMPLETED);
        assertThat(takeover.scans.moves).doesNotContain(ScanState.EXPIRED, ScanState.FAILED_RETRYABLE);

        // A cancel that lands before the first write of the expiry is honoured through the lost-write path.
        Fixture race = new Fixture();
        Scan contested = race.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)),
                NOW.minus(LEASE).minusSeconds(1));
        race.scans.beforeUpdate = () -> {
            Scan current = race.rows.rows.get(contested.scanId());
            race.rows.rows.put(contested.scanId(), current.moveTo(ScanState.CANCEL_REQUESTED, NOW));
        };
        assertThat(race.deliver(race.messageFor(contested))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(race.stored(contested).status()).isEqualTo(ScanState.CANCELLED);
        assertThat(race.scans.moves).containsExactly(ScanState.CANCELLED);
    }

    @Test
    @Tag("SCAN-15")
    @Tag("SCAN-16")
    void SCAN15_SCAN16_aCancelRequestedScanIsCancelledOnDeliveryWhetherOrNotItsLeaseHasLapsed() {
        Fixture stale = new Fixture();
        Scan lapsed = stale.scanIn(ScanState.CANCEL_REQUESTED, NOW.minus(Duration.ofMinutes(20)),
                NOW.minus(LEASE).minusSeconds(1));
        assertThat(stale.deliver(stale.messageFor(lapsed))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(stale.scans.moves).containsExactly(ScanState.CANCELLED);
        assertThat(stale.stored(lapsed).status()).isEqualTo(ScanState.CANCELLED);
    }

    @Test
    @Tag("SCAN-16")
    void SCAN16_aScanTheRelayQueuedFirstIsRunAgainFromTheFreshRowAndCompletesOnce() {
        // The race of the end-to-end flake: the worker read ACCEPTED, then the relay moved the scan to QUEUED, so the
        // worker's own ACCEPTED to QUEUED write loses. The scan can still run, so the delivery runs it again.
        Fixture f = new Fixture();
        Scan accepted = f.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));
        f.scans.beforeUpdate = () -> {
            Scan current = f.rows.rows.get(accepted.scanId());
            f.rows.rows.put(accepted.scanId(), current.moveTo(ScanState.QUEUED, NOW));
        };

        assertThat(f.deliver(f.messageFor(accepted))).isEqualTo(DeliveryOutcome.PROCESSED);

        assertThat(f.stored(accepted).status()).isEqualTo(ScanState.COMPLETED);
        assertThat(f.scans.moves).containsExactly(ScanState.EVALUATING, ScanState.RETRIEVING_EVIDENCE,
                ScanState.PERSISTING, ScanState.COMPLETED);
        assertThat(f.results.rows).hasSize(1);
        assertThat(f.telemetry.results).as("one result counted").containsExactly(accepted.scanId());
        assertThat(f.telemetry.stages).as("no stage counted twice")
                .containsExactly("EVALUATING", "RETRIEVING_EVIDENCE", "PERSISTING");
        assertThat(f.telemetry.failures).isEmpty();
    }

    @Test
    @Tag("SCAN-16")
    void SCAN16_aWriteLostEveryTimeOnARunnableScanAsksForRedeliveryAndLeavesItRunnable() {
        // Another writer wins every compare-and-set but never takes the scan: it stays a working scan whose lease
        // has lapsed. After the capped reruns the delivery answers TRANSIENT (503) so Pub/Sub redelivers it.
        Fixture f = new Fixture();
        Scan lapsed = f.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofMinutes(10)),
                NOW.minus(LEASE).minusSeconds(1));
        int[] raced = {0};
        f.scans.beforeEveryUpdate = () -> {
            raced[0]++;
            Scan current = f.rows.rows.get(lapsed.scanId());
            f.rows.rows.put(lapsed.scanId(), current.takeOver(NOW.minus(LEASE).minusSeconds(1)));
        };

        assertThat(f.deliver(f.messageFor(lapsed))).isEqualTo(DeliveryOutcome.TRANSIENT);

        assertThat(DeliveryOutcome.TRANSIENT.status()).isEqualTo(503);
        assertThat(raced[0]).as("three passes, then it gives up").isEqualTo(3);
        assertThat(f.scans.moves).isEmpty();
        assertThat(f.stored(lapsed).status()).isEqualTo(ScanState.EVALUATING);
        assertThat(f.results.rows).isEmpty();
        assertThat(f.telemetry.stages).isEmpty();
        assertThat(f.telemetry.failures).isEmpty();

        // The redelivery, with the other writer gone, takes the scan over and completes it.
        f.scans.beforeEveryUpdate = null;
        assertThat(f.deliver(f.messageFor(lapsed))).isEqualTo(DeliveryOutcome.PROCESSED);
        assertThat(f.stored(lapsed).status()).isEqualTo(ScanState.COMPLETED);
        assertThat(f.results.rows).hasSize(1);
    }

    @Test
    @Tag("SCAN-16")
    void SCAN16_aLostWriteWhileAnotherDeliveryHoldsTheLeaseOrTheScanIsTerminalIsStillADuplicate() {
        // Another delivery took the scan and holds a live stage lease: it will finish the scan, so this one stops.
        Fixture held = new Fixture();
        Scan accepted = held.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));
        held.scans.beforeUpdate = () -> {
            Scan current = held.rows.rows.get(accepted.scanId());
            held.rows.rows.put(accepted.scanId(),
                    current.moveTo(ScanState.QUEUED, NOW).moveTo(ScanState.EVALUATING, NOW));
        };
        assertThat(held.deliver(held.messageFor(accepted))).isEqualTo(DeliveryOutcome.DUPLICATE);
        assertThat(held.stored(accepted).status()).isEqualTo(ScanState.EVALUATING);
        assertThat(held.scans.moves).isEmpty();
        assertThat(held.results.rows).isEmpty();
        assertThat(held.reader.ruleReads).isZero();

        // The scan went terminal in the meantime: nothing is left to run.
        Fixture terminal = new Fixture();
        Scan queued = terminal.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));
        terminal.scans.beforeUpdate = () -> {
            Scan current = terminal.rows.rows.get(queued.scanId());
            terminal.rows.rows.put(queued.scanId(), current.moveTo(ScanState.EXPIRED, NOW));
        };
        assertThat(terminal.deliver(terminal.messageFor(queued))).isEqualTo(DeliveryOutcome.DUPLICATE);
        assertThat(terminal.stored(queued).status()).isEqualTo(ScanState.EXPIRED);
        assertThat(terminal.scans.moves).isEmpty();
        assertThat(terminal.results.rows).isEmpty();
    }

    /** Records every version the scan moves to; the row is the real in-memory compare-and-set. */
    private static final class RecordingScans implements ScanRepository {
        final ScanFakes.InMemoryScanRepository delegate;
        final List<ScanState> moves = new ArrayList<>();
        final List<Long> versions = new ArrayList<>();
        /** Runs once, just before the next write, to stand in for another writer that got there first. */
        Runnable beforeUpdate;
        /** Runs before every write, for another writer that wins every compare-and-set. */
        Runnable beforeEveryUpdate;

        RecordingScans(ScanFakes.InMemoryScanRepository delegate) {
            this.delegate = delegate;
        }

        @Override
        public AcceptOutcome accept(AcceptCommand command) {
            return delegate.accept(command);
        }

        @Override
        public Optional<Scan> find(UUID scanId) {
            return delegate.find(scanId);
        }

        @Override
        public boolean update(Scan next, long expectedVersion) {
            if (beforeUpdate != null) {
                Runnable hook = beforeUpdate;
                beforeUpdate = null;
                hook.run();
            }
            if (beforeEveryUpdate != null) {
                beforeEveryUpdate.run();
            }
            boolean written = delegate.update(next, expectedVersion);
            if (written) {
                moves.add(next.status());
                versions.add(next.version());
            }
            return written;
        }

        @Override
        public void insertOutbox(OutboxEvent event) {
            delegate.insertOutbox(event);
        }
    }

    /** The fake ruleset reader with bodies for the evidence bundle and switches for each failure. */

    @Test
    @Tag("FR-14")
    @Tag("OBS-16")
    void FR14_OBS16_aFailedMeasurementIsSignalledByClassNameAndNeverChangesTheScan() {
        Fixture f = new Fixture();
        f.reader.failCatalogAge = new IllegalStateException("secret detail that must not travel");
        Scan accepted = f.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));

        assertThat(asTenantA(() -> f.execution.handle(f.messageFor(accepted), 1)))
                .isEqualTo(DeliveryOutcome.PROCESSED);

        assertThat(f.stored(accepted).status()).isEqualTo(ScanState.COMPLETED);
        assertThat(f.telemetry.terminals).isEmpty();
        assertThat(f.telemetry.measurementFailures).containsExactly("IllegalStateException");
    }

    @Test
    @Tag("FR-14")
    void FR14_aCompletedScanIsMeasuredOnceWithItsDeliveryAttemptAndCatalogAge() {
        Fixture f = new Fixture();
        Scan accepted = f.scanIn(ScanState.ACCEPTED, NOW.minusSeconds(60), NOW.minusSeconds(60));

        assertThat(asTenantA(() -> f.execution.handle(f.messageFor(accepted), 3)))
                .isEqualTo(DeliveryOutcome.PROCESSED);

        assertThat(f.telemetry.terminals).hasSize(1);
        ScanMeasurement m = f.telemetry.terminals.get(0);
        assertThat(m.scanId()).isEqualTo(accepted.scanId());
        assertThat(m.outcome()).isEqualTo(ScanState.COMPLETED);
        assertThat(m.retries()).isEqualTo(2);
        assertThat(m.acceptToTerminal()).isEqualTo(Duration.between(NOW.minusSeconds(60), CLOCK.instant()));
        assertThat(m.catalogAge()).contains(Duration.between(f.reader.publishedAt, NOW.minusSeconds(60)));
        assertThat(m.billableTokens()).isZero();
    }

    @Test
    @Tag("FR-14")
    void FR14_aPermanentFailureACancelAndAnExpiryAreMeasuredButARetryableFailureIsNot() {
        Fixture permanent = new Fixture();
        Scan queued = permanent.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        permanent.reader.catalogPresent = false;
        assertThat(permanent.deliver(permanent.messageFor(queued))).isEqualTo(DeliveryOutcome.PERMANENT);
        assertThat(permanent.telemetry.terminals).extracting(ScanMeasurement::outcome)
                .containsExactly(ScanState.FAILED_PERMANENT);

        Fixture cancel = new Fixture();
        Scan requested = cancel.scanIn(ScanState.CANCEL_REQUESTED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        assertThat(cancel.deliver(cancel.messageFor(requested))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(cancel.telemetry.terminals).extracting(ScanMeasurement::outcome)
                .containsExactly(ScanState.CANCELLED);

        Fixture stale = new Fixture();
        Scan abandoned = stale.scanIn(ScanState.EVALUATING, NOW.minus(Duration.ofHours(2)),
                NOW.minus(LEASE).minusSeconds(1));
        assertThat(stale.deliver(stale.messageFor(abandoned))).isEqualTo(DeliveryOutcome.EXPIRED);
        assertThat(stale.telemetry.terminals).extracting(ScanMeasurement::outcome)
                .containsExactly(ScanState.EXPIRED);

        Fixture flaky = new Fixture();
        Scan hit = flaky.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        flaky.reader.failRules = new TransientFailure("DB_UNAVAILABLE");
        assertThat(flaky.deliver(flaky.messageFor(hit))).isEqualTo(DeliveryOutcome.TRANSIENT);
        assertThat(flaky.stored(hit).status()).isEqualTo(ScanState.FAILED_RETRYABLE);
        assertThat(flaky.telemetry.terminals).isEmpty();
    }

    @Test
    @Tag("FR-14")
    void FR14_aTerminalWriteThatLosesItsCompareAndSetIsNotMeasured() {
        Fixture race = new Fixture();
        Scan queued = race.scanIn(ScanState.QUEUED, NOW.minusSeconds(60), NOW.minusSeconds(30));
        race.reader.catalogPresent = false;
        race.reader.whileCheckingCatalog = () -> {
            Scan current = race.rows.rows.get(queued.scanId());
            race.rows.rows.put(queued.scanId(), current.moveTo(ScanState.CANCEL_REQUESTED, NOW));
        };
        assertThat(race.deliver(race.messageFor(queued))).isEqualTo(DeliveryOutcome.CANCELLED);
        assertThat(race.telemetry.terminals).as("only the winning CANCELLED write is measured")
                .extracting(ScanMeasurement::outcome).containsExactly(ScanState.CANCELLED);
    }

    private static final class BodyReader implements PublishedRulesetReader {
        final ScanFakes.FakeRulesetReader base;
        final Map<String, String> bodies = new HashMap<>();
        RuntimeException failRules;
        Runnable whileReadingRules;
        boolean catalogPresent = true;
        Instant publishedAt = NOW.minus(Duration.ofDays(1));
        RuntimeException failCatalogAge;
        Runnable whileCheckingCatalog;
        int ruleReads;

        BodyReader(ScanFakes.FakeRulesetReader base) {
            this.base = base;
        }

        @Override
        public Optional<PublishedPointer> current() {
            return base.current();
        }

        @Override
        public List<PublishedRule> rules(RulesetVersionId ruleset) {
            ruleReads++;
            if (whileReadingRules != null) {
                whileReadingRules.run();
            }
            if (failRules != null) {
                throw failRules;
            }
            return base.rules(ruleset);
        }

        @Override
        public Optional<Instant> catalogPublishedAt(CatalogVersionId catalog) {
            if (failCatalogAge != null) {
                throw failCatalogAge;
            }
            return Optional.ofNullable(publishedAt);
        }

        @Override
        public Map<String, FactDefinition> facts() {
            return base.facts();
        }

        @Override
        public Set<String> provisionalFacts() {
            return base.provisionalFacts();
        }

        @Override
        public Map<String, String> unitBodies(CatalogVersionId catalog, Collection<String> locators) {
            Map<String, String> found = new HashMap<>();
            for (String locator : locators) {
                if (bodies.containsKey(locator)) {
                    found.put(locator, bodies.get(locator));
                }
            }
            return found;
        }

        @Override
        public boolean catalogExists(CatalogVersionId catalog) {
            if (whileCheckingCatalog != null) {
                whileCheckingCatalog.run();
            }
            return catalogPresent && base.catalogExists(catalog);
        }
    }

    private static final class MemoryStore implements EvidenceBundleStore {
        final Map<String, EvidenceBundle> rows = new HashMap<>();

        private static String key(CatalogVersionId catalog, ContentHash ruleSetHash) {
            return catalog.value() + "|" + ruleSetHash.value();
        }

        @Override
        public Optional<EvidenceBundle> find(CatalogVersionId catalog, ContentHash ruleSetHash) {
            return Optional.ofNullable(rows.get(key(catalog, ruleSetHash)));
        }

        @Override
        public void put(EvidenceBundle bundle) {
            rows.putIfAbsent(key(bundle.catalog(), bundle.ruleSetHash()), bundle);
        }
    }

    private static final class RecordingExecutionTelemetry implements ScanTelemetry {
        final List<String> stages = new ArrayList<>();
        final List<UUID> results = new ArrayList<>();
        final List<String> failures = new ArrayList<>();
        final List<ScanMeasurement> terminals = new ArrayList<>();
        final List<String> measurementFailures = new ArrayList<>();

        @Override
        public void measurementFailed(String errorType) {
            measurementFailures.add(errorType);
        }

        @Override
        public void terminal(ScanMeasurement m) {
            terminals.add(m);
        }

        @Override
        public void stage(String stage, Duration took) {
            stages.add(stage);
        }

        @Override
        public void results(ScanResult result) {
            results.add(result.scanId());
        }

        @Override
        public void scanFailed(UUID scanId, String failureReason, String errorType) {
            failures.add(scanId + ":" + failureReason + ":" + errorType);
        }
    }
}
