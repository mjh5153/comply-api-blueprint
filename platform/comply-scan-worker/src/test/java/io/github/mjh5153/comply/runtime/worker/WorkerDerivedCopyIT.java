package io.github.mjh5153.comply.runtime.worker;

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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

/** The worker's registry holds exactly the derived copies the register says the worker owns (DATA-25). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestPushAuthenticator.class, ReaderHooks.class})
@Implements({"DATA-25"})
@SuppressWarnings("unchecked")
class WorkerDerivedCopyIT {
    /** Failsafe runs with the module directory as working directory. */
    static final Path REGISTER = Path.of("..", "data-dictionary", "purpose-register.yaml");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        WorkerTestSupport.workerDatabase(registry);
    }

    @Autowired
    DerivedCopyRegistry registry;

    @Test
    @Tag("DATA-25")
    void DATA25_workerRegistryMatchesTheRegister() throws Exception {
        Map<String, Object> register = new Yaml().load(Files.readString(REGISTER));
        List<Map<String, Object>> inventory = (List<Map<String, Object>>) register.get("derivedCopies");

        Set<String> inWorker = inventory.stream().filter(d -> "worker".equals(d.get("registeredIn")))
                .map(d -> (String) d.get("name")).collect(Collectors.toCollection(TreeSet::new));
        Set<String> registered = registry.all().stream().map(DerivedCopy::name)
                .collect(Collectors.toCollection(TreeSet::new));

        assertThat(registered).isEqualTo(inWorker).containsExactly("evidence_bundle");
    }
}
