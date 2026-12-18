package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ReactorStructureTest {

    private static final List<String> APPROVED_MODULES = List.of(
            "comply-core",
            "comply-adapters",
            "comply-observability",
            "comply-api",
            "comply-ingestion",
            "comply-scan-worker",
            "comply-crawler-perf",
            "comply-traceability-check");

    @Test
    @Tag("ARCH-03")
    @Tag("ARCH-26")
    @Tag("TF-01")
    void ARCH03_ARCH26_TF01_reactorHasExactlyTheApprovedModules() throws Exception {
        String pom = Files.readString(RepoPaths.platformRoot().resolve("pom.xml"));
        Matcher matcher = Pattern.compile("<module>([^<]+)</module>").matcher(pom);
        List<String> modules = new ArrayList<>();
        while (matcher.find()) {
            modules.add(matcher.group(1).trim());
        }
        assertThat(modules).containsExactlyElementsOf(APPROVED_MODULES);
    }

    @Test
    @Tag("PERF-07")
    void PERF07_thePerfHarnessIsTestOnlyAndNoModuleDependsOnIt() throws Exception {
        Path platform = RepoPaths.platformRoot();
        assertThat(platform.resolve("comply-crawler-perf/src/test/java")).isDirectory();
        assertThat(platform.resolve("comply-crawler-perf/src/main")).doesNotExist();
        for (String module : APPROVED_MODULES) {
            if (module.equals("comply-crawler-perf")) {
                continue;
            }
            assertThat(Files.readString(platform.resolve(module).resolve("pom.xml")))
                    .as(module).doesNotContain("<artifactId>comply-crawler-perf</artifactId>");
        }
    }

    /**
     * A deployable reads application.yaml at startup, so snakeyaml must reach its packaged image. A direct test-scoped
     * declaration overrides the starter's compile scope and drops it from the image (found on the P5b dev deploy).
     */
    @Test
    @Tag("ARCH-03")
    @Tag("GCP-09")
    void ARCH03_GCP09_deployablesThatReadYamlConfigKeepSnakeyamlOutOfTestScope() throws Exception {
        Pattern testScopedSnakeyaml = Pattern.compile(
                "<artifactId>snakeyaml</artifactId>\\s*(?:<version>[^<]*</version>\\s*)?<scope>test</scope>");
        for (String module : List.of("comply-api", "comply-ingestion", "comply-scan-worker")) {
            var moduleRoot = RepoPaths.platformRoot().resolve(module);
            assertThat(moduleRoot.resolve("src/main/resources/application.yaml")).as(module).exists();
            String pom = Files.readString(moduleRoot.resolve("pom.xml"));
            assertThat(testScopedSnakeyaml.matcher(pom).find()).as(module + " declares snakeyaml test-scoped").isFalse();
        }
    }
}
