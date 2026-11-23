package io.github.mjh5153.comply.ingestion.domain;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import io.github.mjh5153.comply.shared.domain.SourceId;
import java.util.Objects;

/** Object names for one stored artifact. The content hash is the identity; no time is part of the key (ING-15). */
@Implements({"ING-15"})
public record ArtifactKey(String authority, SourceId sourceId, ContentHash sha256) {

    public ArtifactKey {
        if (authority == null || !authority.matches("^[a-z0-9][a-z0-9-]{0,31}$")) {
            throw new IllegalArgumentException("authority must be a lower-case token");
        }
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(sha256, "sha256");
    }

    public String artifactName() {
        return prefix() + "artifact";
    }

    public String manifestName() {
        return prefix() + "manifest.json";
    }

    private String prefix() {
        return authority + "/" + sourceId.value() + "/" + sha256.value().substring("sha256:".length()) + "/";
    }
}
