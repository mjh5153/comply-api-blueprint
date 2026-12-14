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

/**
 * Logs model_throttled when the model refuses for rate (Vertex 429, RESOURCE_EXHAUSTED), then rethrows (OBS-23). Any
 * other failed HTTP reply is logged as model_call_failed with its status, the provider's status code, the model ID and
 * the location, then rethrown (RGW-OPS-02). Nothing from a request or a reply body is logged.
 */
@Implements({"OBS-23", "RGW-OPS-02"})
public final class ThrottleLoggingModelGateway implements ModelGateway {
    private static final Logger LOG = LoggerFactory.getLogger(ThrottleLoggingModelGateway.class);

    private final ModelGateway delegate;
    private final String location;

    public ThrottleLoggingModelGateway(ModelGateway delegate, String location) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.location = Objects.requireNonNull(location, "location");
    }

    @Override
    public ModelResponse invoke(ModelRequest request) {
        try {
            return delegate.invoke(request);
        } catch (ModelCallException e) {
            if (e.kind() == ModelCallException.Kind.RATE_LIMITED) {
                LOG.warn("model throttled", kv("event", "model_throttled"), kv("model_kind", e.kind().name()));
            } else if (e.httpStatus() != 0) {
                LOG.warn("model call failed", kv("event", "model_call_failed"), kv("model_kind", e.kind().name()),
                        kv("http_status", e.httpStatus()), kv("provider_status", e.providerStatus()),
                        kv("model_id", request == null ? null : request.modelId()), kv("location", location));
            }
            throw e;
        }
    }
}
