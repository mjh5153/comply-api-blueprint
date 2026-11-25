package io.github.mjh5153.comply.adapters.normalize.oscal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.Fixtures;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"NORM-04", "FR-05", "TEST-06"})
class OscalCatalogParserTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private static NormalizationFailure failureOf(OscalCatalogParser parser, byte[] input) {
        NormalizationException e = catchThrowableOfType(NormalizationException.class,
                () -> parser.parse(new ByteArrayInputStream(input)));
        assertThat(e).as("the parser must fail").isNotNull();
        return e.failure();
    }

    private static NormalizationFailure failureOf(byte[] input) {
        return failureOf(new OscalCatalogParser(), input);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static ObjectNode fixture() {
        return (ObjectNode) Fixtures.json("nist/catalog-excerpt.json");
    }

    private static byte[] bytes(ObjectNode root) throws IOException {
        return JSON.writeValueAsBytes(root);
    }

    @Test
    @Tag("NORM-04")
    @Tag("FR-05")
    void NORM04_FR05_theFixtureValidatesAndACatalogThatBreaksTheSchemaFailsSchemaInvalid() throws Exception {
        ParsedSource source = new OscalCatalogParser().parse(
                new ByteArrayInputStream(Fixtures.bytes("nist/catalog-excerpt.json")));

        assertThat(source).isInstanceOf(ParsedSource.JsonDocument.class);
        Object root = ((ParsedSource.JsonDocument) source).root();
        assertThat(root).isInstanceOf(LinkedHashMap.class);
        Map<?, ?> catalog = (Map<?, ?>) ((Map<?, ?>) root).get("catalog");
        assertThat(new ArrayList<Object>(catalog.keySet())).startsWith("uuid", "metadata", "groups");
        assertThat(((Map<?, ?>) catalog.get("metadata")).get("oscal-version")).isEqualTo("1.2.3");

        ObjectNode noUuid = fixture();
        ((ObjectNode) noUuid.get("catalog")).remove("uuid");
        assertThat(failureOf(bytes(noUuid))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);

        ObjectNode unknownProperty = fixture();
        ((ObjectNode) unknownProperty.get("catalog")).put("not-in-oscal", "x");
        assertThat(failureOf(bytes(unknownProperty))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);
    }

    @Test
    @Tag("NORM-04")
    void NORM04_onlyThePinnedOscalVersionIsAccepted() throws Exception {
        assertThat(new OscalCatalogParser().id()).isEqualTo(ParserId.OSCAL_CATALOG_JSON);
        assertThat(OscalSchemas.forVersion("1.2.3")).isPresent();
        assertThat(OscalSchemas.forVersion("1.1.2")).isEmpty();
        assertThat(OscalSchemas.forVersion(null)).isEmpty();

        ObjectNode older = fixture();
        ((ObjectNode) older.get("catalog").get("metadata")).put("oscal-version", "1.1.2");
        assertThat(failureOf(bytes(older))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);

        ObjectNode unstated = fixture();
        ((ObjectNode) unstated.get("catalog").get("metadata")).remove("oscal-version");
        assertThat(failureOf(bytes(unstated))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);

        assertThat(failureOf(utf8("{}"))).isEqualTo(NormalizationFailure.SCHEMA_INVALID);
    }

    @Test
    @Tag("TEST-06")
    void TEST06_oversizedDeepLongOrAmbiguousJsonFailsWithAFixedReason() {
        assertThat(failureOf(new OscalCatalogParser(1024), Fixtures.bytes("nist/catalog-excerpt.json")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("{\"catalog\":{\"uuid\":\"" + "a".repeat(1_000_001) + "\"}}")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("[".repeat(65) + "]".repeat(65))))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("[".repeat(64) + "]".repeat(64))))
                .as("depth 64 is inside the limit; a non-object root is a parse error")
                .isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(utf8("{\"n\":1" + "0".repeat(100) + "}")))
                .isEqualTo(NormalizationFailure.INPUT_TOO_LARGE);
        assertThat(failureOf(utf8("{\"catalog\":{},\"catalog\":{}}"))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(utf8("{} {}"))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(utf8("{\"catalog\":"))).isEqualTo(NormalizationFailure.PARSE_ERROR);
        assertThat(failureOf(new byte[0])).isEqualTo(NormalizationFailure.PARSE_ERROR);

        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("disk gone");
            }
        };
        NormalizationException unreadable = catchThrowableOfType(NormalizationException.class,
                () -> new OscalCatalogParser().parse(broken));
        assertThat(unreadable.failure()).isEqualTo(NormalizationFailure.ARTIFACT_UNREADABLE);
        assertThat(unreadable.getCause()).isNull();
    }
}
