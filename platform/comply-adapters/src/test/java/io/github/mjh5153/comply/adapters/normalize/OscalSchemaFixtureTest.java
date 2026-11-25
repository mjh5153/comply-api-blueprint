package io.github.mjh5153.comply.adapters.normalize;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-04"})
class OscalSchemaFixtureTest {
    private static final JsonSchema OSCAL =
            OfflineJsonSchemas.classpath("comply/schemas/oscal/1.2.3/oscal_catalog_schema.json");

    @Test
    @Tag("NORM-04")
    void NORM04_theTrimmedCatalogConformsToTheVendoredOscalSchema() {
        assertThat(OSCAL.validate(Fixtures.json("nist/catalog-excerpt.json"))).isEmpty();
    }

    @Test
    @Tag("NORM-04")
    void NORM04_theVendoredSchemaRejectsACatalogWithoutMetadata() {
        ObjectNode broken = (ObjectNode) Fixtures.json("nist/catalog-excerpt.json");
        ((ObjectNode) broken.get("catalog")).remove("metadata");

        assertThat(OSCAL.validate(broken)).isNotEmpty();
    }
}
