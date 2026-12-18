package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Command line for perf runs: {@code --scenario <name>[,<name>...] | --weekly}, {@code --mode process|container},
 * {@code --sources <n>}, {@code --out <file>}. Exit 0 when every target is met, 1 on any breach, 2 on a harness error.
 */
public final class PerfMain {
    static final List<String> WEEKLY = List.of("load-warm-1x", "load-warm-2x", "load-warm-10x", "load-cold-1x",
            "fault-mix", "big-artifact");

    private PerfMain() {
    }

    record Options(List<String> scenarios, String mode, Integer sources, Path out) {

        static Options parse(String... args) {
            List<String> scenarios = null;
            String mode = "process";
            Integer sources = null;
            Path out = null;
            for (int i = 0; i < args.length; i++) {
                String flag = args[i];
                switch (flag) {
                    case "--weekly" -> scenarios = only(scenarios, WEEKLY);
                    case "--scenario" -> scenarios = only(scenarios, List.of(value(args, ++i, flag).split(",")));
                    case "--mode" -> mode = value(args, ++i, flag);
                    case "--sources" -> sources = Integer.valueOf(value(args, ++i, flag));
                    case "--out" -> out = Path.of(value(args, ++i, flag));
                    default -> throw new IllegalArgumentException("unknown argument " + flag);
                }
            }
            if (scenarios == null) {
                throw new IllegalArgumentException("give --scenario <name>[,<name>...] or --weekly");
            }
            if (!mode.equals("process") && !mode.equals("container")) {
                throw new IllegalArgumentException("--mode must be process or container, not " + mode);
            }
            if (sources != null && sources < 1) {
                throw new IllegalArgumentException("--sources must be positive");
            }
            return new Options(scenarios, mode, sources, out);
        }

        private static List<String> only(List<String> current, List<String> next) {
            if (current != null) {
                throw new IllegalArgumentException("give --scenario or --weekly once, not both");
            }
            return List.copyOf(next);
        }

        private static String value(String[] args, int i, String flag) {
            if (i >= args.length || args[i].startsWith("--")) {
                throw new IllegalArgumentException(flag + " needs a value");
            }
            return args[i];
        }
    }

    public static void main(String[] args) {
        System.exit(execute(args, System.getenv()));
    }

    /** One scenario's runs; the production one wraps an Orchestrator, tests substitute a fake. */
    interface Runner extends AutoCloseable {
        List<RunResult> run(Scenario scenario) throws Exception;

        @Override
        void close() throws Exception;
    }

    static int execute(String[] args, Map<String, String> env) {
        return execute(args, env, PerfMain::orchestratorRunner);
    }

    private static Runner orchestratorRunner(Options options) throws Exception {
        Path work = Files.createTempDirectory("comply-perf-");
        Orchestrator orchestrator = Orchestrator.start(work, launcher(options.mode(), work), options.mode());
        return new Runner() {
            @Override
            public List<RunResult> run(Scenario s) throws Exception {
                return s.ramp().isEmpty() ? List.of(orchestrator.run(s)) : Ramp.run(s, orchestrator::run);
            }

            @Override
            public void close() throws Exception {
                orchestrator.close();
            }
        };
    }

    interface RunnerFactory {
        Runner create(Options options) throws Exception;
    }

    static int execute(String[] args, Map<String, String> env, RunnerFactory factory) {
        try {
            Options options = Options.parse(args);
            Map<String, Scenario> scenarios = new LinkedHashMap<>();
            for (String name : options.scenarios()) {
                Scenario s = Scenario.load(name);
                scenarios.put(name, options.sources() == null ? s : s.withSources(options.sources()));
            }
            Map<String, Boolean> report = new LinkedHashMap<>();
            scenarios.values().forEach(s -> report.put(s.name(), s.report()));
            List<RunResult> results = new ArrayList<>();
            try (Runner runner = factory.create(options)) {
                for (Scenario s : scenarios.values()) {
                    results.addAll(runner.run(s));
                    // A job killed at its timeout keeps every scenario finished so far.
                    writeBencher(results, report, options.out());
                }
            }
            publish(results, report, options.out(), env);
            return exitCode(results);
        } catch (Throwable e) {
            System.err.println("perf harness error: " + e);
            e.printStackTrace();
            return 2;
        }
    }

    private static ChildLauncher launcher(String mode, Path work) {
        if (mode.equals("container")) {
            Path platform = ChildLauncher.moduleDir(Path.of("").toAbsolutePath()).getParent();
            return ChildLauncher.container(work, platform,
                    Path.of(System.getProperty("user.home"), ".m2", "repository"));
        }
        return ChildLauncher.process(work);
    }

    static int exitCode(List<RunResult> results) {
        return results.stream().allMatch(r -> r.breaches().isEmpty()) ? 0 : 1;
    }

    static void writeBencher(List<RunResult> results, Map<String, Boolean> reportByScenario, Path out) {
        if (out != null) {
            BencherReport.write(results.stream()
                    .filter(r -> reportByScenario.getOrDefault(r.scenario(), false)).toList(), out);
        }
    }

    /** Bencher gets only report:true scenarios; stdout and the GitHub step summary get every run. */
    static void publish(List<RunResult> results, Map<String, Boolean> reportByScenario, Path out,
            Map<String, String> env) {
        writeBencher(results, reportByScenario, out);
        for (RunResult r : results) {
            System.out.println(String.format(Locale.ROOT,
                    "%s: %d sources, %.1f s, rss %s MiB, %d politeness violations, breaches: %s",
                    r.scenario(), r.sources(), r.child().runSeconds(), rss(r), r.politenessViolations(),
                    breaches(r)));
        }
        String summary = env.get("GITHUB_STEP_SUMMARY");
        if (summary != null && !summary.isBlank()) {
            StringBuilder table = new StringBuilder(
                    "\n| Scenario | Sources | Run seconds | RSS MiB | Violations | Breaches |\n")
                    .append("|---|---|---|---|---|---|\n");
            for (RunResult r : results) {
                table.append(String.format(Locale.ROOT, "| %s | %d | %.1f | %s | %d | %s |\n", r.scenario(),
                        r.sources(), r.child().runSeconds(), rss(r), r.politenessViolations(),
                        breaches(r).replace("|", "\\|")));
            }
            try {
                Files.writeString(Path.of(summary), table, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private static String rss(RunResult r) {
        return r.child().rssPeakMiB() == null ? "n/a" : Long.toString(Math.round(r.child().rssPeakMiB()));
    }

    private static String breaches(RunResult r) {
        return r.breaches().isEmpty() ? "none" : String.join("; ", r.breaches());
    }
}
