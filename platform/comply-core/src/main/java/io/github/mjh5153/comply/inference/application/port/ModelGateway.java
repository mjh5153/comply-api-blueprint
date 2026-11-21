package io.github.mjh5153.comply.inference.application.port;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;

/** Vertex AI adapter in Phase 3; bounded tokens by contract (NFR-08). */
@Implements({"TF-04", "NFR-08"})
public interface ModelGateway {
    ModelResponse invoke(ModelRequest request);
}
