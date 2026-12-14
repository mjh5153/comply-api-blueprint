package io.github.mjh5153.comply.runtime.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.shared.domain.CostModel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** RGW-API-12: AI never starts on a default model, location or rate. */
@Implements({"RGW-API-12"})
class AiCostConfigurationTest {
    private static final List<String> REQUIRED = List.of(AiCostConfiguration.MODEL_ID, AiCostConfiguration.LOCATION,
            AiCostConfiguration.INPUT_RATE, AiCostConfiguration.OUTPUT_RATE);

    private static ApplicationContextRunner runner(String flag, String... except) {
        List<String> properties = new ArrayList<>(List.of(AiCostConfiguration.MODEL_ID + "=gemini-x",
                AiCostConfiguration.LOCATION + "=global", AiCostConfiguration.INPUT_RATE + "=250",
                AiCostConfiguration.OUTPUT_RATE + "=1500"));
        properties.removeIf(p -> List.of(except).stream().anyMatch(key -> p.startsWith(key + "=")));
        if (flag != null) {
            properties.add(flag + "=true");
        }
        return new ApplicationContextRunner().withUserConfiguration(AiCostConfiguration.class)
                .withPropertyValues(properties.toArray(String[]::new));
    }

    @Test
    @Tag("RGW-API-12")
    void RGWAPI12_withProposalsOrExplanationsOnEachUnsetKeyIsNamedAndStartupFails() {
        for (String flag : List.of("comply.ai.proposals.enabled", "comply.ai.explanations.enabled")) {
            for (String key : REQUIRED) {
                runner(flag, key).run(context -> {
                    assertThat(context).hasFailed();
                    Throwable root = rootCause(context.getStartupFailure());
                    assertThat(root).isInstanceOf(IllegalStateException.class);
                    assertThat(root.getMessage()).as("%s with %s unset", flag, key)
                            .isEqualTo("AI is enabled, so these must be set: " + key);
                });
            }
            runner(flag, REQUIRED.toArray(String[]::new)).run(context -> assertThat(rootCause(
                    context.getStartupFailure()).getMessage()).isEqualTo("AI is enabled, so these must be set: "
                            + String.join(", ", REQUIRED)));
            runner(flag).run(context -> {
                assertThat(context).hasNotFailed();
                CostModel cost = context.getBean(CostModel.class);
                assertThat(cost).isEqualTo(new CostModel(250, 1500, 30));
            });
        }
    }

    @Test
    @Tag("RGW-API-12")
    void RGWAPI12_withAiOffNothingIsRequiredAndAMissingRateIsZero() {
        runner(null, REQUIRED.toArray(String[]::new)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(CostModel.class)).isEqualTo(new CostModel(0, 0, 30));
        });
        runner(null).withPropertyValues(AiCostConfiguration.INPUT_RATE + "=-1").run(context -> assertThat(
                rootCause(context.getStartupFailure()).getMessage()).contains(AiCostConfiguration.INPUT_RATE));
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root;
    }
}
