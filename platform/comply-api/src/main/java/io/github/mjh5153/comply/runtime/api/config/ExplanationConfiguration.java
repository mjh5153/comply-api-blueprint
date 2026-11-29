package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.JacksonExplanationCodec;
import io.github.mjh5153.comply.adapters.jdbc.JdbcExplanationStore;
import io.github.mjh5153.comply.adapters.jdbc.ScanAdapters;
import io.github.mjh5153.comply.explanation.application.ExplainScan;
import io.github.mjh5153.comply.explanation.application.ExplanationTelemetry;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.domain.ExplanationLimits;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.inference.domain.CostModel;
import io.github.mjh5153.comply.runtime.api.observability.MicrometerExplanationTelemetry;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.scan.application.port.EvidenceBundleStore;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * On-demand explanations (DEC-EXPLAIN-ONDEMAND). Everything here exists only when
 * {@code comply.ai.explanations.enabled} is true, and then startup fails unless every limit and the model id are set:
 * a deployment never runs explanations without a spend ceiling (SEC-06). Failures name the property key and never a
 * value.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "comply.ai.explanations", name = "enabled", havingValue = "true")
@Implements({"DEC-EXPLAIN-ONDEMAND", "SEC-06", "SCAN-22"})
public class ExplanationConfiguration {
    private static final String LIMITS = "comply.ai.explanations.limits.";

    @Bean
    ExplanationLimits explanationLimits(Environment environment) {
        try {
            return new ExplanationLimits(
                    (int) positive(environment, "max-in-flight", Integer.MAX_VALUE),
                    (int) positive(environment, "per-minute", Integer.MAX_VALUE),
                    (int) positive(environment, "max-input-tokens", Integer.MAX_VALUE),
                    (int) positive(environment, "max-output-tokens", Integer.MAX_VALUE),
                    positive(environment, "monthly-tokens", Long.MAX_VALUE),
                    positive(environment, "monthly-cost-micros", Long.MAX_VALUE));
        } catch (IllegalArgumentException e) {
            // Only max-output-tokens can still be refused here: it may not exceed the model call ceiling.
            throw new IllegalStateException(LIMITS + "max-output-tokens is above the model output ceiling");
        }
    }

    private static long positive(Environment environment, String name, long max) {
        String key = LIMITS + name;
        String raw = environment.getProperty(key);
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException(key + " must be set when explanations are enabled");
        }
        long value;
        try {
            value = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalStateException(key + " must be a positive whole number");
        }
        if (value < 1 || value > max) {
            throw new IllegalStateException(key + " must be a positive whole number in range");
        }
        return value;
    }

    @Bean
    ExplanationCodec explanationCodec() {
        return new JacksonExplanationCodec();
    }

    @Bean
    JdbcExplanationStore explanationStore(DataSource dataSource, ExplanationCodec codec,
            ObjectProvider<DerivedCopyRegistry> registry) {
        JdbcExplanationStore store = ScanAdapters.explanationStore(dataSource, codec);
        registry.ifAvailable(r -> r.register(store));
        return store;
    }

    /** The shared evidence bundle table is read on the API pool; the API never builds a bundle. */
    @Bean
    EvidenceBundleStore explanationEvidenceBundles(DataSource dataSource) {
        return ScanAdapters.evidenceBundleStore(dataSource, Clock.systemUTC(), Optional.empty());
    }

    @Bean
    ExplanationTelemetry explanationTelemetry(MeterRegistry registry) {
        return new MicrometerExplanationTelemetry(registry);
    }

    @Bean
    ExplainScan explainScan(ScanReads reads, EvidenceBundleStore explanationEvidenceBundles,
            JdbcExplanationStore store, ModelGateway gateway, ExplanationCodec codec, ExplanationLimits limits,
            ExplanationTelemetry telemetry,
            @Value("${comply.ai.explanations.prompt-version:explanation.v1}") String promptVersion,
            @Value("${comply.ai.vertex.model-id:}") String modelId,
            @Value("${comply.ai.vertex.timeout:PT30S}") String timeout,
            @Value("${comply.ai.cost.input-micros-per-1k:300}") long inputMicros,
            @Value("${comply.ai.cost.output-micros-per-1k:2500}") long outputMicros) {
        if (modelId == null || modelId.isBlank()) {
            throw new IllegalStateException("comply.ai.vertex.model-id must be set when explanations are enabled");
        }
        return new ExplainScan(reads, explanationEvidenceBundles, store, gateway, codec, limits,
                new CostModel(inputMicros, outputMicros), promptVersion, modelId, Duration.parse(timeout), telemetry,
                Clock.systemUTC());
    }
}
