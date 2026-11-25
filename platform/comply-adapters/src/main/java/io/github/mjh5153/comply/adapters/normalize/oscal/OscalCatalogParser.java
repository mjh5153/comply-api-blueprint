package io.github.mjh5153.comply.adapters.normalize.oscal;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.InputBound;
import io.github.mjh5153.comply.normalization.application.port.ArtifactParser;
import io.github.mjh5153.comply.normalization.domain.NormalizationException;
import io.github.mjh5153.comply.normalization.domain.NormalizationFailure;
import io.github.mjh5153.comply.normalization.domain.ParsedSource;
import io.github.mjh5153.comply.normalization.domain.ParserId;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * OSCAL catalog JSON to a neutral tree (FR-04, ARCH-10). Reads with fixed Jackson limits and strict duplicate-key
 * detection, then validates the whole document against the vendored schema for its stated {@code oscal-version}
 * (NORM-04, FR-05). Every number becomes a {@code BigDecimal}, so nothing is rounded.
 */
@Implements({"NORM-04", "FR-04", "FR-05", "ARCH-10", "TEST-06"})
public final class OscalCatalogParser implements ArtifactParser {
    private final ObjectMapper mapper;
    private final long maxBytes;

    public OscalCatalogParser() {
        this(InputBound.MAX_INPUT_BYTES);
    }

    OscalCatalogParser(long maxBytes) {
        this.maxBytes = maxBytes;
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(64)
                        .maxStringLength(1_000_000)
                        .maxNumberLength(100)
                        .maxDocumentLength(InputBound.MAX_INPUT_BYTES)
                        .build())
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .build();
        this.mapper = JsonMapper.builder(factory)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .nodeFactory(JsonNodeFactory.withExactBigDecimals(true))
                .build();
    }

    @Override
    public ParserId id() {
        return ParserId.OSCAL_CATALOG_JSON;
    }

    @Override
    public ParsedSource parse(InputStream in) throws NormalizationException {
        JsonNode root = read(in);
        if (root == null || !root.isObject()) {
            throw new NormalizationException(NormalizationFailure.PARSE_ERROR);
        }
        JsonNode version = root.path("catalog").path("metadata").path("oscal-version");
        Optional<JsonSchema> schema = OscalSchemas.forVersion(version.isTextual() ? version.textValue() : null);
        if (schema.isEmpty() || !schema.get().validate(root).isEmpty()) {
            throw new NormalizationException(NormalizationFailure.SCHEMA_INVALID);
        }
        return new ParsedSource.JsonDocument(neutral(root));
    }

    private JsonNode read(InputStream in) throws NormalizationException {
        try {
            return mapper.readTree(InputBound.bounded(in, maxBytes));
        } catch (StreamConstraintsException e) {
            throw new NormalizationException(NormalizationFailure.INPUT_TOO_LARGE);
        } catch (JsonProcessingException e) {
            throw new NormalizationException(
                    InputBound.exceeded(e) ? NormalizationFailure.INPUT_TOO_LARGE : NormalizationFailure.PARSE_ERROR);
        } catch (IOException e) {
            throw new NormalizationException(InputBound.exceeded(e)
                    ? NormalizationFailure.INPUT_TOO_LARGE : NormalizationFailure.ARTIFACT_UNREADABLE);
        }
    }

    private static Object neutral(JsonNode node) {
        if (node.isObject()) {
            Map<String, Object> result = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties()) {
                result.put(entry.getKey(), neutral(entry.getValue()));
            }
            return result;
        }
        if (node.isArray()) {
            List<Object> result = new ArrayList<>(node.size());
            for (JsonNode item : node) {
                result.add(neutral(item));
            }
            return result;
        }
        if (node.isTextual()) {
            return node.textValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        return null;
    }
}
