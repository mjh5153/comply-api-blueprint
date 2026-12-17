package io.github.mjh5153.comply.perf;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Starts one crawler child (PerfCrawler) and waits for it, at most the scenario's cap. */
public interface ChildLauncher {

    enum Mode { PROCESS, CONTAINER }

    /** How the child ended. A missing result file is the caller's to judge; exit 0 alone is not success. */
    record Launch(int exitCode, boolean oom, boolean timedOut) {
    }

    Launch run(Path configFile, Duration cap);

    /**
     * The child as a plain JVM on this machine, on the module's test classpath, resolving only localhost. The heap is
     * capped at 768 MiB, 75% of the 1 GiB CI container, so the rssMiB target means the same here as there.
     */
    static ChildLauncher process(Path workDir) {
        Path module = moduleDir(Path.of("").toAbsolutePath());
        Path hosts = module.getParent().resolve("test-hosts.txt");
        if (!Files.isRegularFile(hosts)) {
            throw new IllegalStateException("missing " + hosts + ": the child must resolve only localhost");
        }
        String classpath;
        try {
            classpath = module.resolve("target/test-classes") + ":"
                    + Files.readString(module.resolve("target/perf-classpath.txt"), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String java = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        AtomicInteger launches = new AtomicInteger();
        return (configFile, cap) -> {
            Path log = workDir.resolve("child-" + launches.incrementAndGet() + ".log");
            List<String> command = List.of(java, "-Djdk.net.hosts.file=" + hosts, "-Xmx768m",
                    "-XX:+ExitOnOutOfMemoryError", "-cp", classpath, PerfCrawler.class.getName(),
                    configFile.toString());
            return await(new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()), log, cap);
        };
    }

    /** Runs the child to its end or the cap; on the cap it is killed and the launch is marked timed out. */
    static Launch await(ProcessBuilder builder, Path log, Duration cap) {
        Process child;
        try {
            child = builder.start();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        try {
            boolean finished = child.waitFor(cap.toMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                child.destroyForcibly();
                child.waitFor();
            }
            int exit = child.exitValue();
            boolean oomInLog = Files.exists(log)
                    && Files.readString(log, StandardCharsets.UTF_8).contains("OutOfMemoryError");
            // A timed-out child is killed with SIGKILL (137) too, so 137 means OOM only when the cap did not hit.
            boolean oom = oomInLog || (finished && exit == 137);
            return new Launch(exit, oom, !finished);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            child.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the crawler child", e);
        }
    }

    /** The comply-crawler-perf module directory: the one holding target/perf-classpath.txt. */
    static Path moduleDir(Path start) {
        for (Path dir = start; dir != null; dir = dir.getParent()) {
            for (Path candidate : List.of(dir, dir.resolve("comply-crawler-perf"),
                    dir.resolve("platform").resolve("comply-crawler-perf"))) {
                if (candidate.getFileName() != null
                        && candidate.getFileName().toString().equals("comply-crawler-perf")
                        && Files.isRegularFile(candidate.resolve("target/perf-classpath.txt"))) {
                    return candidate;
                }
            }
        }
        throw new IllegalStateException("no comply-crawler-perf/target/perf-classpath.txt above " + start
                + ": run mvn -pl comply-crawler-perf test-compile first");
    }
}
