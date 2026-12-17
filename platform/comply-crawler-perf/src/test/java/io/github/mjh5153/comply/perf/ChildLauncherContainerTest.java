package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.AccessMode;
import com.github.dockerjava.api.model.Bind;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.shaded.com.github.dockerjava.core.command.CreateContainerCmdImpl;

/** The container's create spec, checked without starting it (host networking cannot run on Docker Desktop). */
class ChildLauncherContainerTest {

    private static final Path PLATFORM = Path.of("/repo/platform");
    private static final Path M2 = Path.of("/home/u/.m2/repository");
    private static final Path WORK = Path.of("/tmp/comply-perf-x");

    private static GenericContainer<?> container() {
        return ChildLauncher.containerFor(WORK, PLATFORM, M2, Path.of("/tmp/comply-perf-x/child-a.properties"),
                "/repo/platform/comply-crawler-perf/target/test-classes:/home/u/.m2/repository/a.jar");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theContainerIsThePinnedImageOnTheHostNetwork() {
        GenericContainer<?> c = container();
        assertThat(c.getDockerImageName()).isEqualTo(
                "eclipse-temurin:17-jre@sha256:7b3f930567d8ba7b2abb76dda6a57a4ee8d626e561358e59913dd10a86284acf");
        assertThat(c.getNetworkMode()).isEqualTo("host");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theContainerIsCappedAtOneCpuAndOneGibWithNoSwap() {
        CreateContainerCmd cmd = new CreateContainerCmdImpl(c -> null, null, "img");
        container().getCreateContainerCmdModifiers().forEach(m -> m.modify(cmd));
        assertThat(cmd.getHostConfig().getNanoCPUs()).isEqualTo(1_000_000_000L);
        assertThat(cmd.getHostConfig().getMemory()).isEqualTo(1_073_741_824L);
        assertThat(cmd.getHostConfig().getMemorySwap()).isEqualTo(1_073_741_824L);
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theRepositoryAndPlatformAreReadOnlyAndTheWorkDirIsWritableAtTheSamePaths() {
        List<Bind> binds = container().getBinds();
        assertThat(binds).extracting(Bind::getPath, b -> b.getVolume().getPath(), Bind::getAccessMode)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(M2.toString(), M2.toString(), AccessMode.ro),
                        org.assertj.core.groups.Tuple.tuple(PLATFORM.toString(), PLATFORM.toString(), AccessMode.ro),
                        org.assertj.core.groups.Tuple.tuple(WORK.toString(), WORK.toString(), AccessMode.rw));
    }

    @Test
    @Tag("PERF-06")
    void PERF06_theChildAlwaysGetsTheHostsFileAndAHeapCapOfThreeQuartersOfTheContainer() {
        assertThat(container().getCommandParts()).containsExactly("java",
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
}
