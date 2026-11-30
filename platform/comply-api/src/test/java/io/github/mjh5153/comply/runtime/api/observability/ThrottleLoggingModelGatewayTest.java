package io.github.mjh5153.comply.runtime.api.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.vertex.ThrottleLoggingModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"OBS-23"})
class ThrottleLoggingModelGatewayTest {
    @Test
    @Tag("OBS-23")
    void OBS23_aRateLimitedCallIsLoggedAsModelThrottledAndRethrownUnchanged() {
        ModelCallException limited = new ModelCallException(ModelCallException.Kind.RATE_LIMITED);
        ThrottleLoggingModelGateway gateway = new ThrottleLoggingModelGateway(request -> {
            throw limited;
        });
        LogCapture logs = LogCapture.start();
        try {
            assertThatThrownBy(() -> gateway.invoke(null)).isSameAs(limited);
            assertThat(logs.events("model_throttled")).singleElement()
                    .satisfies(e -> assertThat(e).containsEntry("model_kind", "RATE_LIMITED"));
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("OBS-23")
    void OBS23_otherFailuresAndSuccessesAreNotThrottling() {
        ModelCallException timeout = new ModelCallException(ModelCallException.Kind.TIMEOUT);
        LogCapture logs = LogCapture.start();
        try {
            assertThatThrownBy(() -> new ThrottleLoggingModelGateway(request -> {
                throw timeout;
            }).invoke(null)).isSameAs(timeout);
            assertThat(new ThrottleLoggingModelGateway(request -> null).invoke(null)).isNull();
            assertThat(logs.events("model_throttled")).isEmpty();
        } finally {
            logs.stop();
        }
    }
}
