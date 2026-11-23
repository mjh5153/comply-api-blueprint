package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * TEST-16, PRE-06: no test can reach a live authority. Tests never use the real network, every fetcher a test builds
 * comes with the TLS upstream stub, and every job test passes IngestionTestBeans. Main code reaches the real
 * network in one place only.
 */
@Implements({"TEST-16", "PRE-06"})
class LiveHostIsolationTest {
    private static final Pattern BUILDER = Pattern.compile("SpringApplicationBuilder\\(ComplyIngestionApplication\\.class[^)]*\\)");
    private static final Pattern EXECUTE = Pattern.compile("ComplyIngestionApplication\\.execute\\(([^,]*)");

    @Test
    @Tag("TEST-16")
    @Tag("PRE-06")
    void TEST16_PRE06_noTestCanReachALiveAuthority() throws IOException {
        Path platform = RepoPaths.repoRoot().resolve("platform");
        List<Path> tests = javaFiles(platform, "src/test/java");
        List<Path> main = javaFiles(platform, "src/main/java");
        int fetchers = 0;
        int jobStarts = 0;

        for (Path file : tests) {
            if (file.getFileName().toString().equals("LiveHostIsolationTest.java")) {
                continue; // this file spells out the patterns it looks for
            }
            String source = Files.readString(file, StandardCharsets.UTF_8);
            String name = platform.relativize(file).toString();
            assertThat(source).as("%s uses the real network", name).doesNotContain("FetcherNetwork.system()");
            if (source.contains("new SecureFetcher(")) {
                fetchers++;
                assertThat(source).as("%s builds a fetcher without the upstream stub", name)
                        .containsAnyOf("TlsUpstreams", "FetcherFixtures");
            }
            Matcher builder = BUILDER.matcher(source);
            while (builder.find()) {
                jobStarts++;
                assertThat(builder.group()).as("%s starts the job without IngestionTestBeans", name)
                        .contains("IngestionTestBeans.class");
            }
            Matcher execute = EXECUTE.matcher(source);
            while (execute.find()) {
                jobStarts++;
                assertThat(execute.group(1)).as("%s runs the job without IngestionTestBeans", name)
                        .isEqualTo("List.of(IngestionTestBeans.class)");
            }
        }
        List<String> realNetwork = new ArrayList<>();
        for (Path file : main) {
            if (Files.readString(file, StandardCharsets.UTF_8).contains("FetcherNetwork.system()")) {
                realNetwork.add(file.getFileName().toString());
            }
        }

        // Non-vacuity: the scan saw the fetcher tests, the job tests and the production wiring.
        assertThat(fetchers).isPositive();
        assertThat(jobStarts).isPositive();
        assertThat(realNetwork).containsExactly("IngestionConfiguration.java");
    }

    private static List<Path> javaFiles(Path platform, String root) throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> modules = Files.list(platform)) {
            for (Path module : modules.filter(Files::isDirectory).toList()) {
                Path sources = module.resolve(root);
                if (Files.isDirectory(sources)) {
                    try (Stream<Path> walk = Files.walk(sources)) {
                        walk.filter(path -> path.toString().endsWith(".java")).forEach(files::add);
                    }
                }
            }
        }
        return files.stream().sorted().toList();
    }
}
