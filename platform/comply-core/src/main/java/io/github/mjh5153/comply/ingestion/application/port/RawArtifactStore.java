package io.github.mjh5153.comply.ingestion.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.ContentHash;
import java.util.Optional;

/** Content-addressed, create-only raw store (GCS adapter in Phase 2). */
@Implements({"TF-04", "DATA-36"})
public interface RawArtifactStore {
    ContentHash putIfAbsent(byte[] content, String mediaType);

    Optional<byte[]> get(ContentHash hash);
}
