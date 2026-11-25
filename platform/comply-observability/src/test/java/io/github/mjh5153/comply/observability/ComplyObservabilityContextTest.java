package io.github.mjh5153.comply.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelTracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class ComplyObservabilityContextTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class Minimal {}

    /** Command-line arguments outrank the real process environment, so a developer's own endpoint cannot leak in. */
    static ConfigurableApplicationContext run(String export, String endpoint) {
        return new SpringApplicationBuilder(Minimal.class).web(WebApplicationType.NONE)
                .run("--spring.application.name=comply-observability-test",
                        "--" + ObservabilityEnvironment.EXPORT + "=" + export,
                        "--" + ObservabilityEnvironment.ENDPOINT + "=" + endpoint);
    }

    /**
     * OBS-29: any runtime that depends on the library traces through OpenTelemetry, guards its comply meters, keeps
     * metrics in memory and creates no OTLP exporter while no endpoint is set; with an endpoint, spans get one.
     */
    @Test
    @Tag("OBS-29")
    void OBS29_theLibraryTracesWithOpenTelemetryAndCreatesAnExporterOnlyForAnEndpoint() {
        try (ConfigurableApplicationContext context = run("otlp", "")) {
            assertThat(context.getBean(Tracer.class)).isInstanceOf(OtelTracer.class);
            assertThat(context.getBeansOfType(ComplyMeterTagGuard.class)).hasSize(1);
            assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).isEmpty();
            assertThat(context.getBeansOfType(OtlpMeterRegistry.class)).isEmpty();
            assertThat(context.getBean(MeterRegistry.class)).isInstanceOf(SimpleMeterRegistry.class);
        }
        try (ConfigurableApplicationContext context = run("none", "http://localhost:4318")) {
            assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).hasSize(1);
            assertThat(context.getBeansOfType(OtlpMeterRegistry.class)).isEmpty();
        }
    }
}
