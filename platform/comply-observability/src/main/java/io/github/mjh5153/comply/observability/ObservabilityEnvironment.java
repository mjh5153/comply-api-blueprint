package io.github.mjh5153.comply.observability;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Turns comply.observability.metrics.export and OTEL_EXPORTER_OTLP_ENDPOINT into Boot's management properties
 * (OBS-29). The source is added last, so it only switches off what was not chosen: every explicit property wins.
 */
@Implements({"OBS-29"})
public final class ObservabilityEnvironment implements EnvironmentPostProcessor, Ordered {

    public static final String EXPORT = "comply.observability.metrics.export";
    public static final String ENDPOINT = "OTEL_EXPORTER_OTLP_ENDPOINT";
    static final String SOURCE = "comply-observability";
    static final String BUILD_INFO = "META-INF/build-info.properties";
    private static final String ATTRIBUTES = "management.opentelemetry.resource-attributes";

    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String export = environment.getProperty(EXPORT, "none").strip().toLowerCase(Locale.ROOT);
        String endpoint = endpoint(environment.getProperty(ENDPOINT));
        Map<String, Object> defaults = new LinkedHashMap<>();

        if (export.equals("prometheus")) {
            defaults.put("management.otlp.metrics.export.enabled", "false");
        } else if (export.equals("otlp") && endpoint != null) {
            defaults.put("management.prometheus.metrics.export.enabled", "false");
            defaults.put("management.otlp.metrics.export.url", endpoint + "/v1/metrics");
        } else if (export.equals("otlp") || export.equals("none")) {
            defaults.put("management.prometheus.metrics.export.enabled", "false");
            defaults.put("management.otlp.metrics.export.enabled", "false");
        } else {
            throw new IllegalStateException(EXPORT + " must be one of otlp, prometheus or none");
        }
        if (endpoint != null) {
            defaults.put("management.otlp.tracing.endpoint", endpoint + "/v1/traces");
        }

        String name = environment.getProperty("spring.application.name");
        if (name != null) {
            defaults.put(ATTRIBUTES + "[service.name]", name);
        }
        defaults.put(ATTRIBUTES + "[service.version]", serviceVersion(application.getClassLoader()));

        environment.getPropertySources().addLast(new MapPropertySource(SOURCE, defaults));
    }

    /** Null when unset or blank. The value is never put in a message: it may carry credentials. */
    static String endpoint(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.strip();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            throw new IllegalStateException(ENDPOINT + " is not a valid URL");
        }
        boolean web = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
        if (!web || uri.getHost() == null) {
            throw new IllegalStateException(ENDPOINT + " must be an absolute http or https URL");
        }
        return trimmed;
    }

    static String serviceVersion(ClassLoader loader) {
        try (InputStream in = loader == null ? null : loader.getResourceAsStream(BUILD_INFO)) {
            if (in == null) {
                return "dev";
            }
            Properties build = new Properties();
            build.load(in);
            return build.getProperty("build.version", "dev");
        } catch (IOException e) {
            return "dev";
        }
    }
}
