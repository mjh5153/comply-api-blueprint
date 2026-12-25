package io.github.mjh5153.comply.adapters.evals;

import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Locates the dataset and validates dataset rows and run records against evals/regulatory-intelligence/schemas (draft-07). */
@Implements({"RKG-11"})
final class EvalSchemas {
    private EvalSchemas() {
    }

    /** evals/regulatory-intelligence, found by walking up from the working directory (the module directory). */
    static Path root() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null && !Files.isDirectory(p.resolve("evals/regulatory-intelligence"))) {
            p = p.getParent();
        }
        if (p == null) {
            throw new IllegalStateException("evals/regulatory-intelligence not found");
        }
        return p.resolve("evals/regulatory-intelligence");
    }

    /** The schema violations of {@code doc} against {@code schemas/<name>.schema.json}; empty when it is valid. */
    static List<String> errors(Path root, String name, JsonNode doc) {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
        try (InputStream in = Files.newInputStream(root.resolve("schemas").resolve(name + ".schema.json"))) {
            JsonSchema schema = factory.getSchema(in);
            return schema.validate(doc).stream().map(Object::toString).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
