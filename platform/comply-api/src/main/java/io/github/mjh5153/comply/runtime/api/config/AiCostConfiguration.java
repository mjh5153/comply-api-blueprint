package io.github.mjh5153.comply.runtime.api.config;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CostModel;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The one cost model (decision 8), and the AI startup guard (RGW-API-12): with AI proposals or explanations on, the
 * model id, the location and both token rates must be set, so no default rate or model is ever priced or called. With
 * both off a missing rate is zero, because nothing calls a model.
 */
@Configuration(proxyBeanMethods = false)
@Implements({"OBS-14", "OBS-16", "RGW-API-12"})
public class AiCostConfiguration {
    static final String MODEL_ID = "comply.ai.vertex.model-id";
    static final String LOCATION = "comply.ai.vertex.location";
    static final String INPUT_RATE = "comply.ai.cost.input-micros-per-1k";
    static final String OUTPUT_RATE = "comply.ai.cost.output-micros-per-1k";

    @Bean
    CostModel costModel(@Value("${comply.ai.proposals.enabled:false}") boolean proposals,
            @Value("${comply.ai.explanations.enabled:false}") boolean explanations,
            @Value("${" + MODEL_ID + ":}") String modelId, @Value("${" + LOCATION + ":}") String location,
            @Value("${" + INPUT_RATE + ":}") String inputRate, @Value("${" + OUTPUT_RATE + ":}") String outputRate,
            @Value("${comply.cost.runtime-micros-per-second:30}") long runtimeMicros) {
        if (proposals || explanations) {
            List<String> unset = new ArrayList<>();
            addIfBlank(unset, MODEL_ID, modelId);
            addIfBlank(unset, LOCATION, location);
            addIfBlank(unset, INPUT_RATE, inputRate);
            addIfBlank(unset, OUTPUT_RATE, outputRate);
            if (!unset.isEmpty()) {
                throw new IllegalStateException("AI is enabled, so these must be set: " + String.join(", ", unset));
            }
        }
        return new CostModel(rate(INPUT_RATE, inputRate), rate(OUTPUT_RATE, outputRate), runtimeMicros);
    }

    private static void addIfBlank(List<String> unset, String key, String value) {
        if (value == null || value.isBlank()) {
            unset.add(key);
        }
    }

    private static long rate(String key, String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            long rate = Long.parseLong(value.strip());
            if (rate < 0) {
                throw new IllegalStateException(key + " must be a whole number of at least 0");
            }
            return rate;
        } catch (NumberFormatException e) {
            throw new IllegalStateException(key + " must be a whole number of at least 0");
        }
    }
}
