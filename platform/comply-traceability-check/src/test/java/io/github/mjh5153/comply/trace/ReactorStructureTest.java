package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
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
}
