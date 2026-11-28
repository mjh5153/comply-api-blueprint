package io.github.mjh5153.comply.runtime.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.scan.domain.ScopeKind;
import java.util.List;
import java.util.UUID;

/** The only accepted scope body; an unknown member is refused. */
@Implements({"CTX-06", "DATA-31", "CTX-03"})
@JsonIgnoreProperties(ignoreUnknown = false)
public record ScopeRequest(UUID contextVersionId, UUID supersedes, Regulations regulations, List<Item> items) {
    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Regulations(List<String> include, List<String> exclude) {
    }

    @JsonIgnoreProperties(ignoreUnknown = false)
    public record Item(ScopeKind kind, String ref, Boolean included, String reason) {
    }
}
