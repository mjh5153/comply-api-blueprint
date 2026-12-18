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
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.BindMode;
import org.testcontainers.containers.startupcheck.StartupCheckStrategy;
import org.testcontainers.shaded.com.github.dockerjava.core.command.WaitContainerResultCallback;
import org.testcontainers.utility.DockerImageName;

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
        String classpath = classpath(module);
        String java = ProcessHandle.current().info().command()
                .orElse(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        AtomicInteger launches = new AtomicInteger();
        return (configFile, cap) -> {
            Path log = workDir.resolve("child-" + launches.incrementAndGet() + ".log");
            List<String> command = processCommand(java, hosts, classpath, configFile);
            return await(new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()), log, cap);
        };
    }

    /** The child's command line in process mode, as plain data. */
    static List<String> processCommand(String java, Path hostsFile, String classpath, Path configFile) {
        return List.of(java, "-Djdk.net.hosts.file=" + hostsFile, "-Xmx768m", "-XX:+ExitOnOutOfMemoryError", "-cp",
                classpath, PerfCrawler.class.getName(), configFile.toString());
    }

    String CONTAINER_IMAGE =
            "eclipse-temurin:17-jre@sha256:7b3f930567d8ba7b2abb76dda6a57a4ee8d626e561358e59913dd10a86284acf";

    /**
     * The child in the CI shape: a container of 1 CPU and 1 GiB (no swap) on the host network, with the heap at 75%
     * of the container (768 MiB). The platform directory, the Maven repository and the work directory are bound at
     * the same paths, so the classpath and the config file mean the same inside. The host network lets the child
     * reach the harness's ports on localhost; Docker Desktop for Mac cannot do that, so this runs in CI only.
     */
    static ChildLauncher container(Path workDir, Path platformDir, Path m2Repository) {
        Path hosts = platformDir.resolve("test-hosts.txt");
        if (!Files.isRegularFile(hosts)) {
            throw new IllegalStateException("missing " + hosts + ": the child must resolve only localhost");
        }
        Path module = platformDir.resolve("comply-crawler-perf");
        String classpath = classpath(module);
        AtomicInteger launches = new AtomicInteger();
        return (configFile, cap) -> {
            Path log = workDir.resolve("child-" + launches.incrementAndGet() + ".log");
            ContainerSpec spec = containerSpec(workDir, platformDir, m2Repository, configFile, classpath);
            try (GenericContainer<?> container = spec.toContainer()) {
                container.start();
                String id = container.getContainerId();
                var docker = org.testcontainers.DockerClientFactory.instance().client();
                Integer status = null;
                boolean timedOut = false;
                long began = System.nanoTime();
                try (WaitContainerResultCallback wait = new WaitContainerResultCallback()) {
                    status = docker.waitContainerCmd(id).exec(wait).awaitStatusCode(cap.toSeconds(), TimeUnit.SECONDS);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                } catch (RuntimeException e) {
                    // Only the cap running out is a timeout; any other docker-client error is a harness error.
                    if (Duration.ofNanos(System.nanoTime() - began).compareTo(cap) < 0) {
                        throw e;
                    }
                    timedOut = true;
                }
                boolean oomKilled = false;
                if (timedOut) {
                    try {
                        docker.killContainerCmd(id).exec();
                    } catch (com.github.dockerjava.api.exception.DockerException e) {
                        // already exited between the cap and the kill: nothing left to stop
                    }
                } else {
                    oomKilled = Boolean.TRUE.equals(docker.inspectContainerCmd(id).exec().getState().getOOMKilled());
                }
                String logs = container.getLogs();
                Files.writeString(log, logs, StandardCharsets.UTF_8);
                int exit = status != null ? status : 137;
                return containerLaunch(exit, oomKilled, logs, timedOut);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    /** One bind mount: the same path on the host and inside. */
    record Bind(String path, boolean readOnly) {
    }

    /** The create spec as plain data, so it can be checked without Docker; toContainer() builds the real thing. */
    record ContainerSpec(String image, String networkMode, long nanoCpus, long memoryBytes, long memorySwapBytes,
            List<Bind> binds, List<String> command) {

        GenericContainer<?> toContainer() {
            GenericContainer<?> c = new GenericContainer<>(DockerImageName.parse(image))
                    .withNetworkMode(networkMode)
                    .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withNanoCPUs(nanoCpus)
                            .withMemory(memoryBytes).withMemorySwap(memorySwapBytes))
                    .withCommand(command.toArray(String[]::new))
                    // A child that exits within the startup poll window is a finished run, not a failed start:
                    // its exit code, OOM flag and log are read afterwards like any other.
                    .withStartupCheckStrategy(new StartupCheckStrategy() {
                        @Override
                        public StartupStatus checkStartupState(com.github.dockerjava.api.DockerClient client,
                                String containerId) {
                            return StartupStatus.SUCCESSFUL;
                        }
                    });
            for (Bind bind : binds) {
                c.withFileSystemBind(bind.path(), bind.path(),
                        bind.readOnly() ? BindMode.READ_ONLY : BindMode.READ_WRITE);
            }
            return c;
        }
    }

    /** Image digest, host network, 1 CPU, 1 GiB with no swap, binds and command; nothing is started. */
    static ContainerSpec containerSpec(Path workDir, Path platformDir, Path m2Repository, Path configFile,
            String classpath) {
        String hosts = platformDir.resolve("test-hosts.txt").toString();
        return new ContainerSpec(CONTAINER_IMAGE, "host", 1_000_000_000L, 1_073_741_824L, 1_073_741_824L,
                List.of(new Bind(m2Repository.toString(), true), new Bind(platformDir.toString(), true),
                        new Bind(workDir.toString(), false)),
                List.of("java", "-Djdk.net.hosts.file=" + hosts, "-XX:MaxRAMPercentage=75",
                        "-XX:+ExitOnOutOfMemoryError", "-cp", classpath, PerfCrawler.class.getName(),
                        configFile.toString()));
    }

    /** Out of memory is Docker's OOMKilled flag, a 137 exit that no cap caused, or the JVM's own error in the log. */
    static Launch containerLaunch(int exit, boolean oomKilled, String logs, boolean timedOut) {
        boolean oom = oomKilled || logs.contains("OutOfMemoryError") || (!timedOut && exit == 137);
        return new Launch(exit, oom, timedOut);
    }

    static String classpath(Path module) {
        try {
            return module.resolve("target/test-classes") + ":"
                    + Files.readString(module.resolve("target/perf-classpath.txt"), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
