package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.normalization.domain.NormalizedDocument;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Golden files (TEST-02): the pretty canonical JSON of a whole document, compared byte for byte. Regenerate only on
 * purpose with {@code -Dcomply.golden.update=true}, then review the diff before committing. Surefire runs with the
 * module directory as working directory and passes Maven user properties to the test JVM.
 */
@Implements({"TEST-02"})
public final class Goldens {
    private static final Path DIRECTORY = Path.of("src/test/resources/fixtures/normalize/golden");

    private Goldens() {
    }

    public static void assertMatches(String name, ParserId parser, NormalizedDocument document) throws IOException {
        String actual = CanonicalJson.pretty(CanonicalJson.document(parser, document));
        Path file = DIRECTORY.resolve(name);
        if (Boolean.getBoolean("comply.golden.update")) {
            Files.createDirectories(DIRECTORY);
            Files.writeString(file, actual, StandardCharsets.UTF_8);
            return;
        }
        if (!Files.exists(file)) {
            fail("no golden file " + file + "; generate it with -Dcomply.golden.update=true and review it");
        }
        assertThat(actual).as("golden file %s", name).isEqualTo(Files.readString(file, StandardCharsets.UTF_8));
    }
}
