package io.github.mjh5153.comply.adapters.normalize.oscal;

import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import java.util.Optional;

/** The vendored OSCAL catalog schemas by the catalog's stated {@code oscal-version}; only 1.2.3 is pinned (NORM-04). */
@Implements({"NORM-04"})
public final class OscalSchemas {
    private static final String CATALOG_1_2_3 = "1.2.3";

    private OscalSchemas() {
    }

    public static Optional<JsonSchema> forVersion(String oscalVersion) {
        if (!CATALOG_1_2_3.equals(oscalVersion)) {
            return Optional.empty();
        }
        return Optional.of(Catalog123.SCHEMA);
    }

    /** Loaded on first use: the schema is large and the API and worker never parse OSCAL. */
    private static final class Catalog123 {
        static final JsonSchema SCHEMA =
                OfflineJsonSchemas.classpath("comply/schemas/oscal/1.2.3/oscal_catalog_schema.json");
    }
}
