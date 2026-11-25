package io.github.mjh5153.comply.observability;

import static io.github.mjh5153.comply.observability.ObservabilityEnvironment.ENDPOINT;
import static io.github.mjh5153.comply.observability.ObservabilityEnvironment.EXPORT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.DefaultResourceLoader;

class ObservabilityEnvironmentTest {

    static final String PROMETHEUS = "management.prometheus.metrics.export.enabled";
    static final String OTLP_METRICS = "management.otlp.metrics.export.enabled";
    static final String OTLP_METRICS_URL = "management.otlp.metrics.export.url";
    static final String OTLP_TRACES = "management.otlp.tracing.endpoint";
    static final String SERVICE_NAME = "management.opentelemetry.resource-attributes[service.name]";
    static final String SERVICE_VERSION = "management.opentelemetry.resource-attributes[service.version]";

    /** Only the given properties: the real process environment (which may set the endpoint) is left out. */
    static ConfigurableEnvironment environment(Map<String, Object> properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().addFirst(new MapPropertySource("test", properties));
        return environment;
    }

    static ConfigurableEnvironment processed(Map<String, Object> properties) {
        ConfigurableEnvironment environment = environment(properties);
        new ObservabilityEnvironment().postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }

    /** OBS-29: one switch picks the metrics backend; every other backend is off, and an unknown value stops startup. */
    @Test
    @Tag("OBS-29")
    void OBS29_theExportChoiceSwitchesOffEveryOtherBackendAndAnUnknownChoiceFailsStartup() {
        ConfigurableEnvironment prometheus = processed(Map.of(EXPORT, "prometheus"));
        assertThat(prometheus.getProperty(OTLP_METRICS)).isEqualTo("false");
        assertThat(prometheus.getProperty(PROMETHEUS)).isNull();

        ConfigurableEnvironment otlp = processed(Map.of(EXPORT, "otlp", ENDPOINT, "http://collector:4318/"));
        assertThat(otlp.getProperty(PROMETHEUS)).isEqualTo("false");
        assertThat(otlp.getProperty(OTLP_METRICS)).isNull();
        assertThat(otlp.getProperty(OTLP_METRICS_URL)).isEqualTo("http://collector:4318/v1/metrics");

        for (ConfigurableEnvironment none : new ConfigurableEnvironment[] {
                processed(Map.of(EXPORT, "none")), processed(Map.of())}) {
            assertThat(none.getProperty(PROMETHEUS)).isEqualTo("false");
            assertThat(none.getProperty(OTLP_METRICS)).isEqualTo("false");
        }

        assertThatThrownBy(() -> processed(Map.of(EXPORT, "statsd")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(EXPORT);
    }

    /**
     * OBS-29: spans and metrics leave the process only when an OTLP endpoint is set; a bad endpoint stops startup
     * without echoing it; the switch is a default, so an explicit property (as tests set) still wins.
     */
    @Test
    @Tag("OBS-29")
    void OBS29_nothingIsExportedWithoutAnEndpointAndExplicitPropertiesStillWin() {
        ConfigurableEnvironment noEndpoint = processed(Map.of(EXPORT, "otlp"));
        assertThat(noEndpoint.getProperty(OTLP_TRACES)).isNull();
        assertThat(noEndpoint.getProperty(OTLP_METRICS)).isEqualTo("false");
        assertThat(noEndpoint.getProperty(PROMETHEUS)).isEqualTo("false");

        ConfigurableEnvironment blank = processed(Map.of(EXPORT, "otlp", ENDPOINT, " "));
        assertThat(blank.getProperty(OTLP_TRACES)).isNull();

        ConfigurableEnvironment traces = processed(Map.of(EXPORT, "none", ENDPOINT, "https://collector.internal"));
        assertThat(traces.getProperty(OTLP_TRACES)).isEqualTo("https://collector.internal/v1/traces");
        assertThat(traces.getProperty(OTLP_METRICS)).isEqualTo("false");

        ConfigurableEnvironment explicit = processed(Map.of(EXPORT, "none", PROMETHEUS, "true"));
        assertThat(explicit.getProperty(PROMETHEUS)).isEqualTo("true");

        assertThatThrownBy(() -> processed(Map.of(ENDPOINT, "file:///SECRET-PATH-5c1e")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining(ENDPOINT)
                .hasMessageNotContaining("SECRET-PATH-5c1e");
        assertThatThrownBy(() -> processed(Map.of(ENDPOINT, "http://[bad SECRET-HOST-77d2")))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("SECRET-HOST-77d2");
    }

    /** OBS-29: every span and metric names its service and the build that produced it. */
    @Test
    @Tag("OBS-29")
    void OBS29_resourceAttributesNameTheServiceAndItsBuildVersion(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("META-INF"));
        Files.writeString(dir.resolve("META-INF/build-info.properties"), "build.version=1.2.3\n");

        try (URLClassLoader built = new URLClassLoader(new URL[] {dir.toUri().toURL()}, null);
                URLClassLoader unbuilt = new URLClassLoader(new URL[0], null)) {
            ConfigurableEnvironment withBuild = processedWith(built);
            ConfigurableEnvironment withoutBuild = processedWith(unbuilt);

            assertThat(withBuild.getProperty(SERVICE_NAME)).isEqualTo("comply-ingestion");
            assertThat(withBuild.getProperty(SERVICE_VERSION)).isEqualTo("1.2.3");
            assertThat(withoutBuild.getProperty(SERVICE_VERSION)).isEqualTo("dev");
        }
    }

    private static ConfigurableEnvironment processedWith(ClassLoader loader) {
        SpringApplication application = new SpringApplication();
        application.setResourceLoader(new DefaultResourceLoader(loader));
        ConfigurableEnvironment environment = environment(Map.of("spring.application.name", "comply-ingestion"));
        new ObservabilityEnvironment().postProcessEnvironment(environment, application);
        return environment;
    }
}
