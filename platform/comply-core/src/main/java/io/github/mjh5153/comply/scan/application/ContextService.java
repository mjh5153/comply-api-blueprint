package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.FactValue;
import io.github.mjh5153.comply.rules.domain.PredicateTypeCheck;
import io.github.mjh5153.comply.rules.domain.PublishedRule;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.PublishedRulesetReader;
import io.github.mjh5153.comply.scan.domain.FactAssertion;
import io.github.mjh5153.comply.scan.domain.OperatingContextVersion;
import io.github.mjh5153.comply.scan.domain.PublishedPointer;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Accepts a tenant's operating context as a new immutable version. Only facts a published rule reads, or a named
 * product use case needs, are accepted (DATA-12, DATA-31); every assertion names a defined fact and version (CTX-04).
 * Nothing is derived from the request or from authority documents (NG-10, CTX-01).
 */
@Implements({"DOM-02", "DATA-12", "NG-10", "CTX-01", "CTX-02", "DATA-31"})
public final class ContextService {
    private final ContextRepository contexts;
    private final PublishedRulesetReader published;
    private final ScanSettings settings;
    private final Clock clock;

    public ContextService(ContextRepository contexts, PublishedRulesetReader published, ScanSettings settings,
                          Clock clock) {
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.published = Objects.requireNonNull(published, "published");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public OperatingContextVersion submit(ContextDraft draft) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        List<AssertionDraft> assertions = draft.assertions();
        if (assertions.size() > OperatingContextVersion.MAX_ASSERTIONS) {
            throw new ScanException(ScanError.INVALID_REQUEST);
        }
        Set<String> seen = new HashSet<>();
        for (AssertionDraft assertion : assertions) {
            if (!seen.add(assertion.factId())) {
                throw new ScanException(ScanError.INVALID_REQUEST);
            }
        }

        Map<String, FactDefinition> definitions = published.facts();
        for (AssertionDraft assertion : assertions) {
            FactDefinition definition = definitions.get(assertion.factId());
            if (definition == null || definition.version() != assertion.factVersion()) {
                throw new ScanException(ScanError.FACT_UNDEFINED);
            }
        }

        Set<String> required = requiredFacts();
        for (AssertionDraft assertion : assertions) {
            if (!required.contains(assertion.factId())) {
                throw new ScanException(ScanError.FACT_NOT_REQUIRED);
            }
        }

        for (AssertionDraft assertion : assertions) {
            requireTyped(definitions.get(assertion.factId()), assertion.value());
        }

        if (draft.supersedes() != null && contexts.find(draft.supersedes()).isEmpty()) {
            throw new ScanException(ScanError.CONTEXT_NOT_FOUND);
        }

        Instant now = clock.instant();
        List<FactAssertion> stored = new ArrayList<>();
        for (AssertionDraft assertion : assertions) {
            stored.add(assertion.received(now, isLate(assertion.observedAt(), now)));
        }
        OperatingContextVersion version = new OperatingContextVersion(tenant, UUID.randomUUID(), draft.supersedes(),
                stored, OperatingContextVersion.hashOf(stored), now);
        contexts.insert(version);
        return version;
    }

    public Optional<OperatingContextVersion> get(UUID contextVersionId) {
        TenantContext.requireCurrent();
        return contexts.find(contextVersionId);
    }

    private boolean isLate(Instant observedAt, Instant receivedAt) {
        Duration delay = Duration.between(observedAt, receivedAt);
        return delay.compareTo(settings.lateThreshold()) > 0;
    }

    /** Every fact a published rule reads, plus the named use cases; with no ruleset published, the use cases only. */
    private Set<String> requiredFacts() {
        Set<String> required = new HashSet<>(settings.namedUseCases());
        Optional<PublishedPointer> current = published.current();
        if (current.isPresent()) {
            for (PublishedRule rule : published.rules(current.get().ruleset())) {
                required.addAll(PredicateTypeCheck.factsOf(rule.predicate()));
            }
        }
        return required;
    }

    private static void requireTyped(FactDefinition definition, FactValue value) {
        if (!(value instanceof FactValue.Known known)) {
            return;
        }
        Object raw = known.value();
        boolean ok;
        switch (definition.type()) {
            case BOOLEAN:
                ok = raw instanceof Boolean;
                break;
            case NUMBER:
                ok = raw instanceof BigDecimal;
                break;
            case STRING:
                ok = raw instanceof String text && text.length() <= FactAssertion.MAX_STRING_VALUE;
                break;
            case ENUM:
                ok = raw instanceof String text && definition.allowedValues().contains(text);
                break;
            default:
                ok = false;
        }
        if (!ok) {
            throw new ScanException(ScanError.FACT_VALUE_INVALID);
        }
    }
}
