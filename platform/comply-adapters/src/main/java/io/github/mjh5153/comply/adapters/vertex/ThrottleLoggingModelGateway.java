package io.github.mjh5153.comply.adapters.vertex;

import static net.logstash.logback.argument.StructuredArguments.kv;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Logs model_throttled when the model refuses for rate (Vertex 429, RESOURCE_EXHAUSTED), then rethrows (OBS-23). */
@Implements({"OBS-23"})
public final class ThrottleLoggingModelGateway implements ModelGateway {
    private static final Logger LOG = LoggerFactory.getLogger(ThrottleLoggingModelGateway.class);

    private final ModelGateway delegate;

    public ThrottleLoggingModelGateway(ModelGateway delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public ModelResponse invoke(ModelRequest request) {
        try {
            return delegate.invoke(request);
        } catch (ModelCallException e) {
            if (e.kind() == ModelCallException.Kind.RATE_LIMITED) {
                LOG.warn("model throttled", kv("event", "model_throttled"), kv("model_kind", e.kind().name()));
            }
            throw e;
        }
    }
}
