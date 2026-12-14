package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.ENABLED;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.IN_FLIGHT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MAX_INPUT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MAX_OUTPUT;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MODEL;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MONTHLY_COST;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.MONTHLY_TOKENS;
import static io.github.mjh5153.comply.runtime.api.ExplanationItSupport.PER_MINUTE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.lifecycle.application.DerivedCopyRegistry;
import io.github.mjh5153.comply.lifecycle.application.port.DerivedCopy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

/** Every derived store the API holds is in its registry, and the register's inventory says the same (DATA-25). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {ENABLED, MODEL, AiTestConfiguration.LOCATION,
        AiTestConfiguration.INPUT_RATE, AiTestConfiguration.OUTPUT_RATE,
        IN_FLIGHT + "1", PER_MINUTE + "1", MAX_INPUT + "100000", MAX_OUTPUT + "1000",
        MONTHLY_TOKENS + "100000000", MONTHLY_COST + "100000000000"})
@ActiveProfiles("test")
@Import({io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher.Config.class,
        ExplanationItSupport.Config.class})
@Implements({"DATA-25"})
@SuppressWarnings("unchecked")
class DerivedCopyInventoryIT {
    /** Failsafe runs with the module directory as working directory. */
    static final Path REGISTER = Path.of("..", "data-dictionary", "purpose-register.yaml");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        ExplanationItSupport.database(registry);
    }

    @Autowired
    DerivedCopyRegistry registry;

    static List<Map<String, Object>> derivedCopies() throws Exception {
        Map<String, Object> register = new Yaml().load(Files.readString(REGISTER));
        return (List<Map<String, Object>>) register.get("derivedCopies");
    }

    @Test
    @Tag("DATA-25")
    void DATA25_everyDerivedStoreIsRegistered() throws Exception {
        List<Map<String, Object>> inventory = derivedCopies();

        Set<String> inApi = inventory.stream().filter(d -> "api".equals(d.get("registeredIn")))
                .map(d -> (String) d.get("name")).collect(Collectors.toCollection(TreeSet::new));
        Set<String> registered = registry.all().stream().map(DerivedCopy::name)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(registered).isEqualTo(inApi).containsExactly("scan_explanation");

        for (Map<String, Object> copy : inventory) {
            Object where = copy.get("registeredIn");
            if ("platform".equals(where) || "ingestion".equals(where)) {
                assertThat((String) copy.get("purgeBy")).as("purgeBy of " + copy.get("name")).isNotBlank();
            }
        }

        // The pointer has its own inventory name; the table and its class keep theirs.
        assertThat(inventory).anySatisfy(d -> assertThat(d.get("name")).isEqualTo("current_published_pointer"));
        assertThat(inventory).noneSatisfy(d -> assertThat(d.get("name")).isEqualTo("current_published"));
        Map<String, Object> register = new Yaml().load(Files.readString(REGISTER));
        List<Map<String, Object>> classes = (List<Map<String, Object>>) register.get("classes");
        assertThat(classes).anySatisfy(c -> {
            assertThat(c.get("name")).isEqualTo("current_published");
            assertThat(c.get("table")).isEqualTo("comply.current_published");
        });
    }
}
