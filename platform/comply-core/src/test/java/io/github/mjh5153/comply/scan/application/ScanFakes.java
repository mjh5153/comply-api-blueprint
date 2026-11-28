package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactType;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.port.CommandPublisher;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.OutboxRelayRepository;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.application.AcceptOutcome.Kind;
import io.github.mjh5153.comply.scan.application.port.ScanRepository;
import io.github.mjh5153.comply.scan.application.port.ScanResultRepository;
import io.github.mjh5153.comply.scan.application.port.ScanTelemetry;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.scan.domain.Scan;
import io.github.mjh5153.comply.scan.domain.ScanResult;
import io.github.mjh5153.comply.shared.domain.CatalogVersionId;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.OutboxEvent;
import io.github.mjh5153.comply.shared.domain.RulesetVersionId;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** In-memory ports for the scan service tests. Rows are keyed by the current tenant, as RLS would scope them. */
@Implements({"DOM-02", "DATA-12"})
final class ScanFakes {
    static final TenantId TENANT_A = TenantId.of("00000000-0000-0000-0000-0000000000a1");
    static final TenantId TENANT_B = TenantId.of("00000000-0000-0000-0000-0000000000b2");
    static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final CatalogVersionId CATALOG = CatalogVersionId.of("catalog_2026_11_28_1");
    static final RulesetVersionId RULESET = RulesetVersionId.boundTo(CATALOG);

    private ScanFakes() {
    }

    static ScanSettings settings(Set<String> namedUseCases) {
        return new ScanSettings(Duration.ofHours(1), Duration.ofMinutes(5), 60, Duration.ofDays(7), namedUseCases,
                100, Duration.ofSeconds(30));
    }

    static ContentHash hash(String seed) {
        return ContentHash.of(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static String key(UUID id) {
        return TenantContext.requireCurrent().tenantId().value() + "/" + id;
    }

    static final class InMemoryContextRepository implements ContextRepository {
        private final Map<String, OperatingContextVersion> rows = new HashMap<>();

        @Override
        public void insert(OperatingContextVersion version) {
            rows.put(key(version.contextVersionId()), version);
        }

        @Override
        public Optional<OperatingContextVersion> find(UUID contextVersionId) {
            return Optional.ofNullable(rows.get(key(contextVersionId)));
        }
    }

    static final class InMemoryScopeRepository implements ScopeRepository {
        private final Map<String, AssessmentScopeVersion> rows = new HashMap<>();

        @Override
        public void insert(AssessmentScopeVersion version) {
            rows.put(key(version.scopeVersionId()), version);
        }

        @Override
        public Optional<AssessmentScopeVersion> find(UUID scopeVersionId) {
            return Optional.ofNullable(rows.get(key(scopeVersionId)));
        }
    }

    /** Scans by id; accept stores the scan and reports ACCEPTED. update is the compare-and-set on the version. */
    static final class InMemoryScanRepository implements ScanRepository {
        final Map<UUID, Scan> rows = new HashMap<>();
        final List<AcceptCommand> accepts = new ArrayList<>();

        @Override
        public AcceptOutcome accept(AcceptCommand command) {
            accepts.add(command);
            rows.put(command.scan().scanId(), command.scan());
            return new AcceptOutcome(Kind.ACCEPTED,command.scan(), 1, 1);
        }

        @Override
        public Optional<Scan> find(UUID scanId) {
            return Optional.ofNullable(rows.get(scanId));
        }

        @Override
        public boolean update(Scan next, long expectedVersion) {
            Scan stored = rows.get(next.scanId());
            if (stored == null || stored.version() != expectedVersion) {
                return false;
            }
            rows.put(next.scanId(), next);
            return true;
        }
    }

    static final class InMemoryResultRepository implements ScanResultRepository {
        final Map<UUID, ScanResult> rows = new HashMap<>();

        @Override
        public void insert(ScanResult result) {
            rows.putIfAbsent(result.scanId(), result);
        }

        @Override
        public Optional<ScanResult> find(UUID scanId) {
            return Optional.ofNullable(rows.get(scanId));
        }
    }

    static final class InMemoryRelayRepository implements OutboxRelayRepository {
        final Map<UUID, Instant> published = new HashMap<>();

        @Override
        public void markPublished(UUID eventId, Instant at) {
            published.putIfAbsent(eventId, at);
        }
    }

    /** Records every publish; failNext(n) makes the next n calls throw. */
    static final class RecordingPublisher implements CommandPublisher {
        record Published(String topic, String messageJson, Map<String, String> attributes) {
        }

        final List<Published> published = new ArrayList<>();
        int failNext;

        @Override
        public void publish(String topic, String messageJson, Map<String, String> attributes) {
            if (failNext > 0) {
                failNext--;
                throw new IllegalStateException("simulated publisher failure");
            }
            published.add(new Published(topic, messageJson, Map.copyOf(attributes)));
        }
    }

    static final class RecordingTelemetry implements ScanTelemetry {
        final List<String> requests = new ArrayList<>();
        final List<String> published = new ArrayList<>();
        final List<String> fastPathFailures = new ArrayList<>();
        final List<String> refusals = new ArrayList<>();

        @Override
        public void request(String outcome, String reason) {
            requests.add(outcome + ":" + reason);
        }

        @Override
        public void published(String kind, boolean ok) {
            published.add(kind + ":" + ok);
        }

        @Override
        public void fastPathFailed(UUID eventId, String errorType) {
            fastPathFailures.add(eventId + ":" + errorType);
        }

        @Override
        public void admissionRefused(TenantId tenant, int tenantActive, int globalActive) {
            refusals.add(tenantActive + ":" + globalActive);
        }
    }

    /** The six V8 fact definitions, all provisional, and one published rule reading two of them. */
    static final class FakeRulesetReader implements PublishedRulesetReader {
        final Map<String, FactDefinition> facts = new LinkedHashMap<>();
        final List<PublishedRule> rules = new ArrayList<>();
        Optional<PublishedPointer> pointer = Optional.of(new PublishedPointer(CATALOG, RULESET));

        FakeRulesetReader() {
            define("hipaa.covered_entity", FactType.BOOLEAN, List.of());
            define("hipaa.business_associate", FactType.BOOLEAN, List.of());
            define("hipaa.entity_type", FactType.ENUM,
                    List.of("HEALTH_PLAN", "HEALTH_CARE_CLEARINGHOUSE", "HEALTH_CARE_PROVIDER"));
            define("hipaa.workforce_size", FactType.NUMBER, List.of());
            define("nist.control_baseline", FactType.ENUM, List.of("LOW", "MODERATE", "HIGH"));
            define("nist.system_in_scope", FactType.BOOLEAN, List.of());
            addRule("hipaa:164.104", new Predicate.All(List.of(
                    new Predicate.FactEquals("hipaa.covered_entity", Boolean.TRUE),
                    new Predicate.FactIn("hipaa.entity_type", List.of("HEALTH_PLAN", "HEALTH_CARE_PROVIDER")))));
        }

        private void define(String id, FactType type, List<String> values) {
            facts.put(id, new FactDefinition(id, type, values, 1, true));
        }

        void addRule(String locator, Predicate predicate) {
            rules.add(new PublishedRule(UUID.randomUUID(), locator, predicate, hash(locator), List.of(locator)));
        }

        @Override
        public Optional<PublishedPointer> current() {
            return pointer;
        }

        @Override
        public List<PublishedRule> rules(RulesetVersionId ruleset) {
            return List.copyOf(rules);
        }

        @Override
        public Map<String, FactDefinition> facts() {
            return Map.copyOf(facts);
        }

        @Override
        public Set<String> provisionalFacts() {
            return Set.copyOf(facts.keySet());
        }

        @Override
        public Map<String, String> unitBodies(CatalogVersionId catalog, Collection<String> locators) {
            return Map.of();
        }

        @Override
        public boolean catalogExists(CatalogVersionId catalog) {
            return catalog.equals(CATALOG);
        }
    }
}
