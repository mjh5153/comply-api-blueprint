package io.github.mjh5153.comply.runtime.api.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.vertex.ThrottleLoggingModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"OBS-23", "RGW-OPS-02"})
class ThrottleLoggingModelGatewayTest {
    @Test
    @Tag("OBS-23")
    void OBS23_aRateLimitedCallIsLoggedAsModelThrottledAndRethrownUnchanged() {
        ModelCallException limited = new ModelCallException(ModelCallException.Kind.RATE_LIMITED);
        ThrottleLoggingModelGateway gateway = new ThrottleLoggingModelGateway(request -> {
            throw limited;
        }, "global");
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
            }, "global").invoke(null)).isSameAs(timeout);
            assertThat(new ThrottleLoggingModelGateway(request -> null, "global").invoke(null)).isNull();
            assertThat(logs.events("model_throttled")).isEmpty();
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("RGW-OPS-02")
    void RGWOPS02_aFailedReplyIsLoggedWithItsStatusCodeModelAndLocationOnly() {
        ModelCallException notFound = new ModelCallException(ModelCallException.Kind.UNAVAILABLE, 404, "NOT_FOUND");
        ThrottleLoggingModelGateway gateway = new ThrottleLoggingModelGateway(request -> {
            throw notFound;
        }, "us-central1");
        LogCapture logs = LogCapture.start();
        try {
            assertThatThrownBy(() -> gateway.invoke(new ModelRequest("change-impact.v3", "gemini-x", "{}", 64)))
                    .isSameAs(notFound);
            assertThat(logs.events("model_call_failed")).singleElement().satisfies(e -> assertThat(e)
                    .containsEntry("http_status", 404).containsEntry("provider_status", "NOT_FOUND")
                    .containsEntry("model_id", "gemini-x").containsEntry("location", "us-central1")
                    .containsEntry("model_kind", "UNAVAILABLE"));
            assertThat(logs.events("model_throttled")).isEmpty();
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("RGW-OPS-02")
    void RGWOPS02_aSuccessOrAFailureWithoutAnHttpReplyIsNotLoggedAsAFailedCall() {
        LogCapture logs = LogCapture.start();
        try {
            for (ModelCallException.Kind kind : ModelCallException.Kind.values()) {
                ModelCallException failure = new ModelCallException(kind);
                assertThatThrownBy(() -> new ThrottleLoggingModelGateway(request -> {
                    throw failure;
                }, "global").invoke(null)).isSameAs(failure);
            }
            // a 2xx reply logs nothing either
            assertThat(new ThrottleLoggingModelGateway(request -> null, "global").invoke(null)).isNull();
            assertThat(logs.events("model_call_failed")).isEmpty();
        } finally {
            logs.stop();
        }
    }
}
