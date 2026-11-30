package io.github.mjh5153.comply.trace;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** AC-17: every alert policy links to a runbook heading that exists, and the runbook covers each rehearsal. */
@Implements({"AC-17"})
class RunbookTest {
    static final Path RUNBOOK = RepoPaths.repoRoot().resolve("docs/runbooks/operations.md");
    static final Path MONITORING = RepoPaths.repoRoot().resolve("infra/terraform/modules/operations-monitoring/main.tf");

    @Test
    @Tag("AC-17")
    void AC17_theRunbookHasASectionForEveryAlertAnchorAndEveryRehearsal() throws IOException {
        String runbook = Files.readString(RUNBOOK);
        assertThat(runbook).startsWith("<!-- implements: ");

        List<String> anchors = new ArrayList<>();
        Matcher m = Pattern.compile("\\$\\{var\\.runbook_url\\}#([a-z0-9-]+)").matcher(Files.readString(MONITORING));
        while (m.find()) {
            anchors.add(m.group(1));
        }
        assertThat(anchors).as("the five alert policies each link to a runbook anchor").hasSize(5);

        List<String> slugs = new ArrayList<>();
        for (String line : runbook.split("\n")) {
            if (line.startsWith("#")) {
                String title = line.replaceFirst("^#+\\s*", "").toLowerCase();
                slugs.add(title.replaceAll("[^a-z0-9 -]", "").replace(' ', '-'));
            }
        }
        assertThat(slugs).containsAll(anchors);

        assertThat(runbook).contains("cost_micros", "over_budget", "P5b", "/internal/derived-state/check",
                "/v1/admin/scans/{scanId}/replay", "DeadLetterReplayIT", "MigrationRollbackIT",
                "db/rollback/R11__operational_readiness.sql");
    }
}
