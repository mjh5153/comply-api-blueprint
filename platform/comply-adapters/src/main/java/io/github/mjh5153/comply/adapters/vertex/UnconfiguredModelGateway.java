package io.github.mjh5153.comply.adapters.vertex;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;

/** Used when comply.ai.vertex.project is blank: every call fails closed as UNAVAILABLE (INV-20). */
@Implements({"INV-20", "GCP-07"})
public final class UnconfiguredModelGateway implements ModelGateway {
    @Override
    public ModelResponse invoke(ModelRequest request) {
        throw new ModelCallException(ModelCallException.Kind.UNAVAILABLE);
    }
}
