package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Executes every sql block of the carry-forward runbook against the migrated schema, so the runbook cannot rot. */
@Implements({"RKG-05"})
class CarryForwardRunbookQueriesIT {
    static final PostgresTestDatabase DB = PostgresTestDatabase.get();
    private static final Path RUNBOOK = Path.of("..", "..", "docs", "runbooks", "carry-forward.md");

    @Test
    @Tag("RKG-05")
    void RKG05_everyRunbookQueryParsesAndRunsAgainstTheMigratedSchema() throws IOException {
        List<String> queries = new ArrayList<>();
        Matcher m = Pattern.compile("```sql\\n(.*?)```", Pattern.DOTALL).matcher(Files.readString(RUNBOOK));
        while (m.find()) {
            queries.add(m.group(1).trim().replaceAll(";\\s*$", ""));
        }
        // three pre-deploy queries plus the reconciliation
        assertThat(queries).hasSize(4);
        for (String q : queries) {
            assertThat(DB.admin().sql(q).query().listOfRows()).as(q).isEmpty();
        }
    }
}
