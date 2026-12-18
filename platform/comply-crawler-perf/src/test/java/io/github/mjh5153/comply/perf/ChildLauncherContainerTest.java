package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The container's create spec and how its end is classified, checked as plain data: no Docker is started. */
class ChildLauncherContainerTest {

    private static final Path PLATFORM = Path.of("/repo/platform");
    private static final Path M2 = Path.of("/home/u/.m2/repository");
    private static final Path WORK = Path.of("/tmp/comply-perf-x");

    private static ChildLauncher.ContainerSpec spec() {
        return ChildLauncher.containerSpec(WORK, PLATFORM, M2, Path.of("/tmp/comply-perf-x/child-a.properties"),
                "/repo/platform/comply-crawler-perf/target/test-classes:/home/u/.m2/repository/a.jar");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theContainerIsThePinnedImageOnTheHostNetwork() {
        assertThat(spec().image()).isEqualTo(
                "eclipse-temurin:17-jre@sha256:7b3f930567d8ba7b2abb76dda6a57a4ee8d626e561358e59913dd10a86284acf");
        assertThat(spec().networkMode()).isEqualTo("host");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theContainerIsCappedAtOneCpuAndOneGibWithNoSwap() {
        assertThat(spec().nanoCpus()).isEqualTo(1_000_000_000L);
        assertThat(spec().memoryBytes()).isEqualTo(1_073_741_824L);
        assertThat(spec().memorySwapBytes()).isEqualTo(1_073_741_824L);
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theRepositoryAndPlatformAreReadOnlyAndTheWorkDirIsWritableAtTheSamePaths() {
        assertThat(spec().binds()).containsExactly(
                new ChildLauncher.Bind(M2.toString(), true),
                new ChildLauncher.Bind(PLATFORM.toString(), true),
                new ChildLauncher.Bind(WORK.toString(), false));
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theChildAlwaysGetsTheHostsFileAndAHeapCapOfThreeQuartersOfTheContainer() {
        assertThat(spec().command()).containsExactly("java",
                "-Djdk.net.hosts.file=/repo/platform/test-hosts.txt", "-XX:MaxRAMPercentage=75",
                "-XX:+ExitOnOutOfMemoryError", "-cp",
                "/repo/platform/comply-crawler-perf/target/test-classes:/home/u/.m2/repository/a.jar",
                "io.github.mjh5153.comply.perf.PerfCrawler", "/tmp/comply-perf-x/child-a.properties");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theDockerOomFlagTheExitCodeOrTheLogMarkTheRunAsOutOfMemory() {
        assertThat(ChildLauncher.containerLaunch(137, true, "", false).oom()).isTrue();
        assertThat(ChildLauncher.containerLaunch(1, false, "java.lang.OutOfMemoryError: Java heap space", false).oom())
                .isTrue();
        assertThat(ChildLauncher.containerLaunch(137, false, "", false).oom()).isTrue();
        assertThat(ChildLauncher.containerLaunch(0, false, "", false)).isEqualTo(
                new ChildLauncher.Launch(0, false, false));
        // a cap kill also ends in 137 but is a timeout, not an OOM
        assertThat(ChildLauncher.containerLaunch(137, false, "", true)).isEqualTo(
                new ChildLauncher.Launch(137, false, true));
    }

    @Test
    @Tag("PERF-06")
    void PERF06_aChildThatCrashesAtOnceIsAFailedRunWithNoResult(@TempDir Path dir) {
        ChildLauncher.Launch crashed = ChildLauncher.containerLaunch(1, false, "Error: Could not find main class", false);
        List<String> breaches = new ArrayList<>();
        ChildResult result = Orchestrator.readResult(dir.resolve("result.json"), crashed, breaches);
        assertThat(result.exitCode()).isEqualTo(1);
        assertThatThrownBy(() -> Orchestrator.checkPriming("s", crashed, dir.resolve("result.json"), dir))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @Tag("PERF-06")
    void PERF06_containerModeNeedsTheHostsFileLikeProcessMode(@TempDir Path dir) {
        assertThatThrownBy(() -> ChildLauncher.container(dir, dir, dir))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("test-hosts.txt");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theProcessChildResolvesOnlyTheTestHostsFileAndHasAFixedHeapCap() {
        List<String> command = ChildLauncher.processCommand("/jdk/bin/java", PLATFORM.resolve("test-hosts.txt"),
                "/cp/a.jar", Path.of("/tmp/c.properties"));
        assertThat(command).contains("-Djdk.net.hosts.file=/repo/platform/test-hosts.txt", "-Xmx768m",
                "-XX:+ExitOnOutOfMemoryError");
        assertThat(command).noneMatch(a -> a.contains("MaxRAMPercentage"));
        assertThat(command.get(0)).isEqualTo("/jdk/bin/java");
        assertThat(command.get(command.size() - 1)).isEqualTo("/tmp/c.properties");
    }
}
