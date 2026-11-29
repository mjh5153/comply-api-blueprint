package io.github.mjh5153.comply.adapters.inference;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import io.github.mjh5153.comply.explanation.application.port.ExplanationCodec;
import io.github.mjh5153.comply.explanation.domain.Explanation;
import io.github.mjh5153.comply.explanation.domain.ExplanationInput;
import io.github.mjh5153.comply.explanation.domain.ExplanationItem;
import io.github.mjh5153.comply.explanation.domain.InvalidExplanationException;
import io.github.mjh5153.comply.explanation.domain.RuleEvidence;
import java.util.ArrayList;
import java.util.List;

/**
 * Encodes the explanation model input and decodes its output against the vendored explanation/1 schema. The schema
 * file cannot carry an implements comment, so this class carries the IDs (AGT-19, AGT-20).
 */
@Implements({"AGT-19", "AGT-20", "SCAN-22"})
public final class JacksonExplanationCodec implements ExplanationCodec {
    /** Bounds the parser before schema validation; 500 items of 600 characters is well inside it. */
    private static final int MAX_DECODE_CHARS = 1_048_576;
    /** The output is an object holding an array of objects holding an array: four levels, with room to spare. */
    private static final int MAX_DECODE_NESTING = 16;

    private static final ObjectMapper JSON = JsonMapper.builder().build();

    private static final ObjectMapper DECODE = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DECODE_NESTING).build())
                    .build())
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final JsonSchema schema =
            OfflineJsonSchemas.classpath("comply/schemas/explanation/1/explanation.schema.json");

    @Override
    public String encodeInput(ExplanationInput input) {
        // Keys are added in alphabetical order at every level, so the same input always gives the same bytes.
        ObjectNode doc = JSON.createObjectNode();
        ObjectNode evidence = doc.putObject("evidence");
        input.evidenceByLocator().forEach(evidence::put);
        ArrayNode rules = doc.putArray("rules");
        for (RuleEvidence rule : input.rules()) {
            ObjectNode r = rules.addObject();
            strings(r.putArray("locators"), rule.locators());
            strings(r.putArray("matched"), rule.matched());
            strings(r.putArray("missingFacts"), rule.missingFacts());
            r.put("ruleId", rule.ruleId());
            r.put("status", rule.status().name());
            strings(r.putArray("trace"), rule.trace());
        }
        doc.put("scanId", input.scanId().toString());
        try {
            return JSON.writeValueAsString(doc);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot encode the explanation input");
        }
    }

    @Override
    public Explanation decode(String outputJson) {
        if (outputJson == null || outputJson.length() > MAX_DECODE_CHARS) {
            throw new InvalidExplanationException();
        }
        JsonNode node;
        try {
            node = DECODE.readTree(outputJson);
        } catch (JsonProcessingException e) {
            throw new InvalidExplanationException();
        }
        if (node == null || !schema.validate(node).isEmpty()) {
            throw new InvalidExplanationException();
        }
        try {
            List<ExplanationItem> items = new ArrayList<>();
            for (JsonNode item : node.get("items")) {
                List<String> locators = new ArrayList<>();
                item.get("citedLocators").forEach(l -> locators.add(l.asText()));
                items.add(new ExplanationItem(item.get("ruleId").asText(), item.get("summary").asText(), locators));
            }
            return new Explanation(items);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new InvalidExplanationException();
        }
    }

    private static void strings(ArrayNode out, List<String> values) {
        values.forEach(out::add);
    }
}
