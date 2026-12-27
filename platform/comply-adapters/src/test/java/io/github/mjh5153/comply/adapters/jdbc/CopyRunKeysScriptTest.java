package io.github.mjh5153.comply.adapters.jdbc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.review.domain.CopyRun;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** db-bootstrap.sh names the copy request keys in SQL; every such list must equal CopyRun's. */
@Implements({"RKG-15"})
class CopyRunKeysScriptTest {
    static final Path SCRIPT = Path.of("../../infra/terraform/modules/comply-stack/db-bootstrap.sh");
    static final Pattern KEY_LIST = Pattern.compile("(?i)request_key\\s+(?:NOT\\s+)?IN\\s*\\(([^)]*)\\)");

    @Test
    @Tag("RKG-15")
    void RKG15_everyRequestKeyListInTheBootstrapScriptEqualsTheCopyKeys() throws Exception {
        String script = Files.readString(SCRIPT, StandardCharsets.UTF_8);
        Matcher m = KEY_LIST.matcher(script);
        List<List<String>> lists = new ArrayList<>();
        while (m.find()) {
            lists.add(Arrays.stream(m.group(1).split(","))
                    .map(s -> s.trim().replaceAll("^'|'$", "")).toList());
        }
        assertThat(lists).as("request_key IN lists in db-bootstrap.sh").hasSizeGreaterThanOrEqualTo(2)
                .allSatisfy(l -> assertThat(l).containsExactlyElementsOf(CopyRun.REQUEST_KEYS));
    }
}
