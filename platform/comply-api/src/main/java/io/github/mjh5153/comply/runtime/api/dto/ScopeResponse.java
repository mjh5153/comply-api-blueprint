package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.AssessmentScopeVersion;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A stored scope version with its pinned context, prefixes and items in submitted order (CTX-03). */
@Implements({"CTX-03", "DOM-02", "DATA-13"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ScopeResponse(UUID scopeVersionId, UUID contextVersionId, UUID supersedes, Regulations regulations,
                            List<Item> items, String contentHash, Instant createdAt) {
    public static ScopeResponse of(AssessmentScopeVersion version) {
        return new ScopeResponse(version.scopeVersionId(), version.contextVersionId(), version.supersedes(),
                new Regulations(version.includedPrefixes(), version.excludedPrefixes()),
                version.items().stream()
                        .map(i -> new Item(i.kind().name(), i.ref(), i.included(), i.reason())).toList(),
                version.contentHash().value(), version.createdAt());
    }

    public record Regulations(List<String> include, List<String> exclude) {
    }

    public record Item(String kind, String ref, boolean included, String reason) {
    }
}
