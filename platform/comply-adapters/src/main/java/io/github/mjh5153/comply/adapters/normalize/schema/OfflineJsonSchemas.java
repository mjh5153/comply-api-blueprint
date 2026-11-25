package io.github.mjh5153.comply.adapters.normalize.schema;

import com.networknt.schema.AbsoluteIri;
import com.networknt.schema.JsonMetaSchema;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.resource.InputStreamSource;
import com.networknt.schema.resource.SchemaLoader;
import io.github.mjh5153.comply.Implements;
import java.io.IOException;
import java.io.InputStream;

/**
 * JSON Schema (draft-07) that never touches the network. The library tries custom loaders before its built-in
 * classpath and URI loaders, and this loader answers every IRI: one under {@link #BASE} maps to the classpath
 * {@code comply/schemas/}, anything else yields a source that fails when opened. So no {@code $ref} is ever fetched
 * (FR-05, NORM-04: schemas are pinned and vendored).
 */
@Implements({"FR-05", "NORM-04"})
public final class OfflineJsonSchemas {
    public static final String BASE = "https://comply.invalid/schemas/";

    private static final JsonMetaSchema DRAFT07 = JsonMetaSchema.builder(JsonMetaSchema.getV7())
            .format(new Rfc3339DateTimeFormat()).build();

    private static final JsonSchemaFactory FACTORY = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7,
            builder -> builder.metaSchema(DRAFT07).schemaLoaders(loaders -> loaders.values(list -> list.add(0, new ClasspathOnly()))));

    private OfflineJsonSchemas() {
    }

    public static JsonSchemaFactory draft07() {
        return FACTORY;
    }

    public static JsonSchema classpath(String resource) {
        InputStream in = OfflineJsonSchemas.class.getClassLoader().getResourceAsStream(resource);
        if (in == null) {
            throw new IllegalStateException("missing schema resource " + resource);
        }
        try (in) {
            return FACTORY.getSchema(in);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read schema resource " + resource, e);
        }
    }

    private static final class ClasspathOnly implements SchemaLoader {
        @Override
        public InputStreamSource getSchema(AbsoluteIri iri) {
            String value = iri.toString();
            if (value.startsWith(BASE)) {
                String resource = "comply/schemas/" + value.substring(BASE.length());
                return () -> {
                    InputStream in = OfflineJsonSchemas.class.getClassLoader().getResourceAsStream(resource);
                    if (in == null) {
                        throw new IOException("no vendored schema for " + value);
                    }
                    return in;
                };
            }
            return () -> {
                throw new IOException("remote schema refused: " + value);
            };
        }
    }
}
