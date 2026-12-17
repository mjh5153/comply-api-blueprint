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
 * comes with the TLS upstream stub, and every job test passes IngestionTestBeans, or, in comply-crawler-perf,
 * PerfBeans (PERF-07). Main code reaches the real
 * network in one place only.
 */
@Implements({"TEST-16", "PRE-06", "PERF-07"})
class LiveHostIsolationTest {
    private static final String JOB = "ComplyIngestionApplication";
    /** Any way of naming the real network: FetcherNetwork.system(), FetcherNetwork::system, a static import. */
    private static final Pattern REAL_NETWORK = Pattern.compile(
            "FetcherNetwork(\\.|::)system|import static [\\w.]*FetcherNetwork\\.(system|\\*)");
    private static final Pattern FETCHER_BUILT = Pattern.compile(
            "new SecureFetcher\\(|SecureFetcher::new|FetcherFixtures\\.fetcher\\(");
    /** The stub is actually started or asked for a network, not merely mentioned in a comment or an import. */
    private static final Pattern STUB_USED = Pattern.compile(
            "TlsUpstreams\\.start\\(|\\.(network|networkResolvingTo|untrustedNetwork)\\(|PerfNetwork\\.forOrigin\\(");
    private static final Pattern JOB_CLASS = Pattern.compile(JOB + "\\.class");
    private static final Pattern JOB_EXECUTE = Pattern.compile(JOB + "\\.execute\\(([^,]*)");
    private static final Pattern JOB_OTHER_ENTRY = Pattern.compile(
            JOB + "::|" + JOB + "\\.main\\(|import static [\\w.]*" + JOB + "\\.");

    @Test
    @Tag("TEST-16")
    @Tag("PRE-06")
    @Tag("PERF-07")
    void TEST16_PRE06_PERF07_noTestCanReachALiveAuthority() throws IOException {
        Path platform = RepoPaths.repoRoot().resolve("platform");
        List<Path> tests = javaFiles(platform, "src/test/java");
        List<Path> main = javaFiles(platform, "src/main/java");
        List<String> violations = new ArrayList<>();
        int fetchers = 0;
        int jobStarts = 0;
        boolean perfStartsJob = false;

        for (Path file : tests) {
            if (file.getFileName().toString().equals("LiveHostIsolationTest.java")) {
                continue; // this file spells out the patterns it looks for
            }
            String source = Files.readString(file, StandardCharsets.UTF_8);
            // Line breaks and indentation must not hide a pattern: match on the text with all whitespace removed
            // where the pattern has none of its own (the job patterns), and on the text with whitespace runs
            // collapsed otherwise.
            String collapsed = source.replaceAll("\\s+", " ").replace(" . ", ".").replace(". ", ".")
                    .replace(" .", ".").replace(" (", "(");
            String flat = source.replaceAll("\\s+", "");
            String name = platform.relativize(file).toString();
            boolean fixtures = file.getFileName().toString().equals("FetcherFixtures.java");

            if (REAL_NETWORK.matcher(collapsed).find()) {
                violations.add(name + " uses the real network");
            }
            if (FETCHER_BUILT.matcher(collapsed).find()) {
                fetchers++;
                // FetcherFixtures is the one place that constructs a fetcher; it takes the network as a parameter,
                // so each test that calls it is held to the stub requirement instead.
                boolean takesNetwork = fixtures && collapsed.contains("fetcher(FetcherNetwork network");
                if (!takesNetwork && !STUB_USED.matcher(collapsed).find()) {
                    violations.add(name + " builds a fetcher without actually using the TlsUpstreams stub");
                }
            }
            Matcher jobClass = JOB_CLASS.matcher(flat);
            while (jobClass.find()) {
                jobStarts++;
                boolean perfChild = name.startsWith("comply-crawler-perf/")
                        && argumentsContain(flat, jobClass.end(), "PerfBeans.class");
                perfStartsJob |= perfChild;
                if (!perfChild && !argumentsContainTestBeans(flat, jobClass.end())) {
                    violations.add(name + " starts the job without IngestionTestBeans");
                }
            }
            Matcher execute = JOB_EXECUTE.matcher(flat);
            while (execute.find()) {
                jobStarts++;
                if (!execute.group(1).equals("List.of(IngestionTestBeans.class)")) {
                    violations.add(name + " runs the job without IngestionTestBeans");
                }
            }
            if (JOB_OTHER_ENTRY.matcher(flat).find()) {
                violations.add(name + " reaches the job through an entry point this check cannot verify");
            }
            // @SpringBootTest starts the job's context with the real network bean, and this check cannot see the test
            // beans being supplied, so it is not allowed anywhere in the ingestion module.
            if (flat.contains("@SpringBootTest") && file.toString().contains("comply-ingestion")) {
                violations.add(name + " uses @SpringBootTest, which would wire the real network");
            }
        }
        if (perfStartsJob) {
            Path perfBeans = platform.resolve(
                    "comply-crawler-perf/src/test/java/io/github/mjh5153/comply/perf/PerfBeans.java");
            String beans = Files.exists(perfBeans) ? Files.readString(perfBeans, StandardCharsets.UTF_8) : "";
            if (!beans.contains("@Primary") || !beans.contains("PerfNetwork.forOrigin(")
                    || beans.contains("@Configuration")) {
                violations.add("PerfBeans must override beans with @Primary, build its network through "
                        + "PerfNetwork.forOrigin( and not be a @Configuration");
            }
        }
        List<String> realNetwork = new ArrayList<>();
        for (Path file : main) {
            if (REAL_NETWORK.matcher(Files.readString(file, StandardCharsets.UTF_8)).find()) {
                realNetwork.add(file.getFileName().toString());
            }
        }

        assertThat(violations).isEmpty();
        // Non-vacuity: the scan saw the fetcher tests, the job tests and the production wiring.
        assertThat(fetchers).isPositive();
        assertThat(jobStarts).isPositive();
        assertThat(realNetwork).containsExactly("IngestionConfiguration.java");
    }

    /** True when the call whose argument list starts at {@code from} (just after a class literal) names the test beans. */
    private static boolean argumentsContainTestBeans(String flat, int from) {
        return argumentsContain(flat, from, "IngestionTestBeans.class");
    }

    private static boolean argumentsContain(String flat, int from, String needle) {
        int depth = 1;
        int i = from;
        while (i < flat.length() && depth > 0) {
            char c = flat.charAt(i++);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            }
        }
        return flat.substring(from, i).contains(needle);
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
