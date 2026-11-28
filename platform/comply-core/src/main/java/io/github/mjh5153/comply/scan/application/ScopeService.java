package io.github.mjh5153.comply.scan.application;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.application.port.ContextRepository;
import io.github.mjh5153.comply.scan.application.port.ScopeRepository;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import io.github.mjh5153.comply.scan.domain.ScanError;
import io.github.mjh5153.comply.scan.domain.ScanException;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.github.mjh5153.comply.tenancy.application.TenantContext;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Accepts a tenant's assessment scope as a new immutable version pinned to one of its context versions. */
@Implements({"DOM-02", "CTX-03"})
public final class ScopeService {
    private final ScopeRepository scopes;
    private final ContextRepository contexts;
    private final Clock clock;

    public ScopeService(ScopeRepository scopes, ContextRepository contexts, Clock clock) {
        this.scopes = Objects.requireNonNull(scopes, "scopes");
        this.contexts = Objects.requireNonNull(contexts, "contexts");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public AssessmentScopeVersion submit(ScopeDraft draft) {
        TenantId tenant = TenantContext.requireCurrent().tenantId();
        if (draft.contextVersionId() == null || contexts.find(draft.contextVersionId()).isEmpty()) {
            throw new ScanException(ScanError.CONTEXT_NOT_FOUND);
        }
        AssessmentScopeVersion version;
        try {
            // The constructor holds the prefix, item and size limits and the content hash.
            version = new AssessmentScopeVersion(tenant, UUID.randomUUID(), draft.contextVersionId(),
                    draft.supersedes(), draft.includedPrefixes(), draft.excludedPrefixes(), draft.items(),
                    AssessmentScopeVersion.hashOf(draft.includedPrefixes(), draft.excludedPrefixes(), draft.items()),
                    clock.instant());
        } catch (IllegalArgumentException e) {
            throw new ScanException(ScanError.INVALID_REQUEST);
        }
        if (draft.supersedes() != null && scopes.find(draft.supersedes()).isEmpty()) {
            throw new ScanException(ScanError.SCOPE_NOT_FOUND);
        }
        scopes.insert(version);
        return version;
    }

    public Optional<AssessmentScopeVersion> get(UUID scopeVersionId) {
        TenantContext.requireCurrent();
        return scopes.find(scopeVersionId);
    }
}
