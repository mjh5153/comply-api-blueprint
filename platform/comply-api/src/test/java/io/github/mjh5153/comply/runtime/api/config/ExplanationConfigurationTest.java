package io.github.mjh5153.comply.runtime.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.explanation.application.ExplainScan;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.scan.application.ScanReads;
import io.github.mjh5153.comply.shared.domain.CostModel;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * Explanations never start without a spend ceiling and a model id (SEC-06); the default prompt version is
 * explanation.v2 in the code and in application.yaml (RGW-API-09).
 */
@Implements({"SEC-06", "RGW-API-09"})
class ExplanationConfigurationTest {
    private static final String P = "comply.ai.explanations.";
    private static final List<String> LIMIT_KEYS = List.of("max-in-flight", "per-minute", "max-input-tokens",
            "max-output-tokens", "monthly-tokens", "monthly-cost-micros");

    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(ExplanationConfiguration.class)
                .withBean(DataSource.class, () -> mock(DataSource.class))
                .withBean(ScanReads.class, () -> mock(ScanReads.class))
                .withBean(CostModel.class, () -> new CostModel(300, 2500, 30))
                .withBean(ModelGateway.class, () -> request -> {
                    throw new IllegalStateException("the model is not called in this test");
                })
                .withBean(SimpleMeterRegistry.class);
    }

    private static List<String> allSet(String... except) {
        List<String> properties = new ArrayList<>(List.of(P + "enabled=true", "comply.ai.vertex.model-id=test-model",
                P + "limits.max-in-flight=2", P + "limits.per-minute=10", P + "limits.max-input-tokens=10000",
                P + "limits.max-output-tokens=1000", P + "limits.monthly-tokens=1000000",
                P + "limits.monthly-cost-micros=1000000"));
        List<String> skipped = List.of(except);
        properties.removeIf(p -> skipped.stream().anyMatch(key -> p.startsWith(key + "=")));
        return properties;
    }

    @Test
    @Tag("SEC-06")
    void SEC06_flagOnWithAMissingLimitRefusesToStart() {
        for (String key : LIMIT_KEYS) {
            List<String> properties = allSet(P + "limits." + key);
            properties.add(P + "limits." + key + "=");
            runner().withPropertyValues(properties.toArray(String[]::new)).run(context -> {
                assertThat(context).hasFailed();
                Throwable root = rootCause(context.getStartupFailure());
                assertThat(root).isInstanceOf(IllegalStateException.class);
                assertThat(root.getMessage()).contains(P + "limits." + key);
            });
        }
        runner().withPropertyValues(allSet("comply.ai.vertex.model-id").toArray(String[]::new)).run(context -> {
            assertThat(context).hasFailed();
            Throwable root = rootCause(context.getStartupFailure());
            assertThat(root).isInstanceOf(IllegalStateException.class);
            assertThat(root.getMessage()).contains("comply.ai.vertex.model-id");
        });
        runner().withPropertyValues(allSet().toArray(String[]::new)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ExplainScan.class);
        });
    }

    @Test
    @Tag("SEC-06")
    void SEC06_flagOffStartsWithNoExplainScan() {
        runner().withPropertyValues(P + "enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ExplainScan.class);
        });
        runner().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(ExplainScan.class);
        });
    }

    @Test
    @Tag("SEC-06")
    void SEC06_failureNamesTheKeyAndNeverTheValue() {
        List<String> properties = allSet(P + "limits.max-input-tokens");
        properties.add(P + "limits.max-input-tokens=secret-value-123");
        runner().withPropertyValues(properties.toArray(String[]::new)).run(context -> {
            Throwable root = rootCause(context.getStartupFailure());
            assertThat(root.getMessage()).contains(P + "limits.max-input-tokens").doesNotContain("secret-value-123");
        });
    }

    @Test
    @Tag("SEC-06")
    void SEC06_outputLimitAboveTheModelCeilingRefusesToStart() {
        String above = String.valueOf(ModelRequest.MAX_OUTPUT_TOKENS + 1);
        List<String> properties = allSet(P + "limits.max-output-tokens");
        properties.add(P + "limits.max-output-tokens=" + above);
        runner().withPropertyValues(properties.toArray(String[]::new)).run(context -> {
            assertThat(context).hasFailed();
            Throwable root = rootCause(context.getStartupFailure());
            assertThat(root).isInstanceOf(IllegalStateException.class);
            assertThat(root.getMessage()).contains(P + "limits.max-output-tokens").doesNotContain(above);
        });
    }

    @Test
    @Tag("RGW-API-09")
    void RGWAPI09_theCodeDefaultPromptVersionIsExplanationV2() {
        // allSet() never sets comply.ai.explanations.prompt-version, so the bean takes the @Value fallback.
        runner().withPropertyValues(allSet().toArray(String[]::new)).run(context -> {
            assertThat(context).hasNotFailed();
            Field field = ExplainScan.class.getDeclaredField("promptVersion");
            field.setAccessible(true);
            assertThat(field.get(context.getBean(ExplainScan.class))).isEqualTo("explanation.v2");
        });
    }

    @Test
    @Tag("RGW-API-09")
    void RGWAPI09_theApplicationYamlDefaultPromptVersionIsExplanationV2() throws IOException {
        PropertySource<?> yaml = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml")).get(0);
        assertThat(yaml.getProperty(P + "prompt-version")).isEqualTo("explanation.v2");
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable t = failure;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }
}
