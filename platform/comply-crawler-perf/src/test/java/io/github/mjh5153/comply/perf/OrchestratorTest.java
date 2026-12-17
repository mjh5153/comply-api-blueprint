package io.github.mjh5153.comply.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** PerfCrawler writes no result when the job throws or Spring fails: a missing result is a failed run. */
class OrchestratorTest {
    static final ChildLauncher.Launch EXIT_0 = new ChildLauncher.Launch(0, false, false);
    static final ChildLauncher.Launch EXIT_1 = new ChildLauncher.Launch(1, false, false);

    private static ChildResult valid() {
        return new ChildResult(0, 10, 1, 2, 3, 4, 5, 60, null, 7, 0.1, 0, 0);
    }

    @Test
    @Tag("PERF-06")
    void PERF06_aMissingGarbageOrEmptyResultFileIsAFailedRun(@TempDir Path dir) throws Exception {
        Path missing = dir.resolve("missing.json");
        Path garbage = Files.writeString(dir.resolve("garbage.json"), "{not json");
        Path empty = Files.createFile(dir.resolve("empty.json"));

        for (Path file : List.of(missing, garbage, empty)) {
            for (ChildLauncher.Launch launch : List.of(EXIT_0, EXIT_1)) {
                List<String> breaches = new ArrayList<>();
                assertThat(Orchestrator.readResult(file, launch, breaches).exitCode())
                        .as("%s with process exit %d", file.getFileName(), launch.exitCode()).isNotZero();
            }
        }
        List<String> garbageBreaches = new ArrayList<>();
        Orchestrator.readResult(garbage, EXIT_0, garbageBreaches);
        assertThat(garbageBreaches).singleElement().asString().startsWith("child result unreadable");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_exitZeroWithoutAResultIsABreach(@TempDir Path dir) {
        List<String> breaches = new ArrayList<>();
        ChildResult result = Orchestrator.readResult(dir.resolve("none.json"), EXIT_0, breaches);
        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(breaches).containsExactly("child exited 0 but wrote no result");
    }

    @Test
    @Tag("PERF-06")
    void PERF06_aValidResultKeepsTheProcessExitCode(@TempDir Path dir) {
        Path file = dir.resolve("result.json");
        valid().write(file);

        List<String> breaches = new ArrayList<>();
        assertThat(Orchestrator.readResult(file, new ChildLauncher.Launch(3, true, false), breaches).exitCode())
                .isEqualTo(3);
        assertThat(Orchestrator.readResult(file, EXIT_0, breaches)).isEqualTo(valid());
        assertThat(breaches).isEmpty();
    }

    @Test
    @Tag("PERF-06")
    void PERF06_primingFailsClosedUnlessTheChildExitedZeroAndWroteAResult(@TempDir Path dir) {
        Path file = dir.resolve("prime.json");
        assertThatThrownBy(() -> Orchestrator.checkPriming("smoke", EXIT_0, file, dir))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("priming run failed")
                .hasMessageContaining("child exited 0 but wrote no result");
        assertThatThrownBy(() -> Orchestrator.checkPriming("smoke", new ChildLauncher.Launch(0, false, true), file,
                dir)).isInstanceOf(IllegalStateException.class).hasMessageContaining("priming run failed");

        valid().write(file);
        assertThatThrownBy(() -> Orchestrator.checkPriming("smoke", EXIT_1, file, dir))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("priming run failed");
        Orchestrator.checkPriming("smoke", EXIT_0, file, dir);
    }
}
