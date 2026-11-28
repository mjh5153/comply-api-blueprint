package io.github.mjh5153.comply.adapters.inference;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.JsonSchema;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.normalize.schema.OfflineJsonSchemas;
import io.github.mjh5153.comply.inference.application.port.StageCodec;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.inference.domain.ChangeImpact;
import io.github.mjh5153.comply.inference.domain.Confidence;
import io.github.mjh5153.comply.inference.domain.ConfidenceLevel;
import io.github.mjh5153.comply.inference.domain.EvidenceUnit;
import io.github.mjh5153.comply.inference.domain.FailClosed;
import io.github.mjh5153.comply.inference.domain.FailReason;
import io.github.mjh5153.comply.inference.domain.ImpactClass;
import io.github.mjh5153.comply.inference.domain.RuleProposal;
import io.github.mjh5153.comply.inference.domain.StageContract;
import io.github.mjh5153.comply.inference.domain.StageInput;
import io.github.mjh5153.comply.inference.domain.UnitImpact;
import io.github.mjh5153.comply.inference.domain.VerifierCode;
import io.github.mjh5153.comply.inference.domain.VerifierFinding;
import io.github.mjh5153.comply.inference.domain.VerifierVerdict;
import io.github.mjh5153.comply.inference.domain.VerifierView;
import io.github.mjh5153.comply.rules.domain.FactDefinition;
import io.github.mjh5153.comply.rules.domain.Predicate;
import io.github.mjh5153.comply.rules.domain.PredicateTypeCheck;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/** Loads and validates the P3b stage schemas under comply/schemas (the JSON files cannot carry implements comments). */
@Implements({"AGT-23", "AGT-24", "AGT-14", "FR-06", "NORM-11", "AGT-18", "AGT-17"})
public final class JacksonStageCodec implements StageCodec {
    /** Bounds the parser before Jackson runs; the safe-output gate enforces the tighter output limit first. */
    private static final int MAX_DECODE_CHARS = 65536;
    /** A number whose exponent is larger than this is refused, so plain-writing a BigDecimal stays small. */
    private static final int MAX_NUMBER_SCALE = 1000;

    /**
     * The nesting bound for model output, checked by the parser before schema validation or any recursive decoding
     * runs, so deeply nested output fails as SCHEMA_INVALID instead of overflowing the stack. The deepest legal
     * output is a rule-proposal/1 at predicate depth {@link PredicateTypeCheck#MAX_DEPTH} (16): three envelope
     * levels (document, predicate, root node), two more per all/any level (the node and its "of" array) and one for
     * a fact.in "values" array, so 3 + 15 x 2 + 1 = 34. Change-impact and verifier output nest three deep. 64 leaves
     * room above 34 while staying far below the depth at which the recursive schema check, {@code predicate()} and
     * the type check could exhaust a thread stack (Jackson's default is 1000).
     */
    static final int MAX_DECODE_NESTING = 64;

    private static final ObjectMapper JSON = configure(JsonMapper.builder()).build();

    /** Reads model output only; evidence bodies and encoding use {@link #JSON}. */
    private static final ObjectMapper DECODE = configure(JsonMapper.builder(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(MAX_DECODE_NESTING).build())
            .build())).build();

    private static JsonMapper.Builder configure(JsonMapper.Builder builder) {
        return builder
                .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    private final Map<String, JsonSchema> schemas = new HashMap<>();

    public JacksonStageCodec() {
        for (String name : List.of("predicate/1/predicate", "change-impact/1/change-impact",
                "rule-proposal/1/rule-proposal", "verifier-findings/1/verifier-findings", "impact-input/1/impact-input",
                "proposal-input/1/proposal-input", "verifier-input/1/verifier-input")) {
            schemas.put(name.substring(0, name.lastIndexOf('/')),
                    OfflineJsonSchemas.classpath("comply/schemas/" + name + ".schema.json"));
        }
    }

    @Override
    public String encode(AgentStage stage, StageInput input) {
        StageContract contract = StageContract.of(stage);
        ObjectNode doc = toTree(contract, input);
        validate(contract.inputSchema(), doc);
        String json = write(doc);
        if (json.getBytes(StandardCharsets.UTF_8).length > contract.maxInputBytes()) {
            throw new FailClosed(FailReason.SIZE_EXCEEDED);
        }
        return json;
    }

    @Override
    public ChangeImpact decodeImpact(String json) {
        JsonNode n = parse("change-impact/1", json);
        try {
            List<UnitImpact> units = new ArrayList<>();
            for (JsonNode u : n.get("units")) {
                units.add(new UnitImpact(u.get("locator").asText(), ImpactClass.valueOf(u.get("impact").asText())));
            }
            return new ChangeImpact(units);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
    }

    @Override
    public RuleProposal decodeProposal(String json) {
        JsonNode n = parse("rule-proposal/1", json);
        RuleProposal proposal;
        try {
            proposal = new RuleProposal(n.get("unitLocator").asText(), predicate(n.get("predicate").get("root")),
                    strings(n.get("requiredFacts")), strings(n.get("ambiguities")),
                    new Confidence(ConfidenceLevel.valueOf(n.get("confidence").get("predicate").asText()),
                            ConfidenceLevel.valueOf(n.get("confidence").get("citation").asText())),
                    strings(n.get("supportingLocators")), n.get("operation").asText());
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException e) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        // JSON Schema cannot say "requiredFacts equals the facts the predicate names" (AGT-24)
        if (!new TreeSet<>(proposal.requiredFacts()).equals(PredicateTypeCheck.factsOf(proposal.predicate()))) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        return proposal;
    }

    @Override
    public VerifierVerdict decodeVerdict(String json) {
        JsonNode n = parse("verifier-findings/1", json);
        try {
            List<VerifierFinding> findings = new ArrayList<>();
            for (JsonNode f : n.get("findings")) {
                findings.add(new VerifierFinding(VerifierCode.valueOf(f.get("code").asText()),
                        f.get("locator").asText()));
            }
            return new VerifierVerdict(VerifierVerdict.Outcome.valueOf(n.get("outcome").asText()), findings);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
    }

    @Override
    public Predicate decodePredicate(String json) {
        JsonNode n = parse("predicate/1", json);
        try {
            return predicate(n.get("root"));
        } catch (IllegalArgumentException | NullPointerException | ArithmeticException e) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
    }

    @Override
    public String encodeProposal(RuleProposal proposal) {
        ObjectNode n = JSON.createObjectNode();
        n.put("schemaVersion", "rule-proposal/1");
        n.put("operation", RuleProposal.OPERATION);
        n.put("unitLocator", proposal.unitLocator());
        n.set("predicate", predicateDocument(proposal.predicate()));
        n.set("requiredFacts", stringArray(proposal.requiredFacts()));
        n.set("ambiguities", stringArray(proposal.ambiguities()));
        ObjectNode confidence = n.putObject("confidence");
        confidence.put("predicate", proposal.confidence().predicate().name());
        confidence.put("citation", proposal.confidence().citation().name());
        n.set("supportingLocators", stringArray(proposal.supportingLocators()));
        return write(n);
    }

    @Override
    public String encodePredicate(Predicate predicate) {
        return write(predicateDocument(predicate));
    }

    private JsonNode parse(String schema, String json) {
        if (json == null || json.length() > MAX_DECODE_CHARS) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        JsonNode node;
        try {
            // A nesting depth over MAX_DECODE_NESTING is a StreamConstraintsException, a JsonProcessingException.
            node = DECODE.readTree(json);
        } catch (JsonProcessingException e) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        validate(schema, node);
        return node;
    }

    private void validate(String schema, JsonNode node) {
        if (node == null || !schemas.get(schema).validate(node).isEmpty()) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
    }

    private static String write(JsonNode node) {
        try {
            return JSON.writeValueAsString(sorted(node));
        } catch (JsonProcessingException e) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
    }

    /** Keys sorted at every level, so the same document always gives the same bytes (EVAL-05). */
    private static JsonNode sorted(JsonNode n) {
        if (n.isObject()) {
            TreeMap<String, JsonNode> keys = new TreeMap<>();
            n.fields().forEachRemaining(e -> keys.put(e.getKey(), sorted(e.getValue())));
            ObjectNode out = JSON.createObjectNode();
            keys.forEach(out::set);
            return out;
        }
        if (n.isArray()) {
            ArrayNode out = JSON.createArrayNode();
            n.forEach(c -> out.add(sorted(c)));
            return out;
        }
        return n;
    }

    // ---- input documents ----

    private static ObjectNode toTree(StageContract contract, StageInput input) {
        ObjectNode doc = JSON.createObjectNode();
        doc.put("schemaVersion", contract.inputSchema());
        if (contract.stage() == AgentStage.CHANGE_IMPACT && input instanceof StageInput.ImpactInput in) {
            ArrayNode units = doc.putArray("units");
            in.units().forEach(u -> units.add(unit(u)));
            ObjectNode bodies = doc.putObject("publishedBodies");
            in.publishedBodies().forEach((locator, body) -> bodies.set(locator, body(body)));
        } else if (contract.stage() == AgentStage.RULE_PROPOSAL && input instanceof StageInput.ProposalInput in) {
            doc.set("unit", unit(in.unit()));
            doc.set("definitions", units(in.definitions()));
            ArrayNode facts = doc.putArray("facts");
            for (FactDefinition f : in.facts()) {
                ObjectNode fact = facts.addObject();
                fact.put("factId", f.factId());
                fact.put("type", f.type().name());
                fact.set("allowedValues", stringArray(f.allowedValues()));
            }
            ArrayNode prior = doc.putArray("priorFindings");
            for (VerifierFinding f : in.priorFindings()) {
                prior.addObject().put("code", f.code().name()).put("locator", f.locator());
            }
        } else if (contract.stage() == AgentStage.VERIFIER && input instanceof StageInput.VerifierInput in) {
            VerifierView view = in.proposal();
            ObjectNode proposal = doc.putObject("proposal");
            proposal.put("unitLocator", view.unitLocator());
            proposal.set("predicate", predicateDocument(view.predicate()));
            proposal.set("requiredFacts", stringArray(view.requiredFacts()));
            proposal.set("supportingLocators", stringArray(view.supportingLocators()));
            doc.set("unit", unit(in.unit()));
            doc.set("definitions", units(in.definitions()));
        } else {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        return doc;
    }

    private static ArrayNode units(List<EvidenceUnit> units) {
        ArrayNode out = JSON.createArrayNode();
        units.forEach(u -> out.add(unit(u)));
        return out;
    }

    private static ObjectNode unit(EvidenceUnit u) {
        ObjectNode n = JSON.createObjectNode();
        n.put("locator", u.locator());
        if (u.parentLocator() == null) {
            n.putNull("parentLocator");
        } else {
            n.put("parentLocator", u.parentLocator());
        }
        n.put("kind", u.kind());
        n.set("body", body(u.bodyJson()));
        return n;
    }

    private static JsonNode body(String bodyJson) {
        try {
            JsonNode body = JSON.readTree(bodyJson);
            if (body == null || !body.isObject()) {
                throw new FailClosed(FailReason.SOURCE_UNREADABLE);
            }
            return body;
        } catch (JsonProcessingException e) {
            throw new FailClosed(FailReason.SOURCE_UNREADABLE);
        }
    }

    private static ArrayNode stringArray(List<String> values) {
        ArrayNode out = JSON.createArrayNode();
        values.forEach(out::add);
        return out;
    }

    // ---- predicate/1 ----

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(s -> out.add(s.asText()));
        return out;
    }

    private static List<Predicate> children(JsonNode array) {
        List<Predicate> out = new ArrayList<>();
        array.forEach(c -> out.add(predicate(c)));
        return out;
    }

    /** 50 and 50.0 are one number: trailing zeros stripped, no negative scale. */
    private static BigDecimal number(JsonNode n) {
        return normalized(n.decimalValue());
    }

    private static Predicate predicate(JsonNode n) {
        switch (n.get("op").asText()) {
            case "all":
                return new Predicate.All(children(n.get("of")));
            case "any":
                return new Predicate.Any(children(n.get("of")));
            case "not":
                return new Predicate.Not(predicate(n.get("of")));
            case "fact.equals":
                JsonNode v = n.get("value");
                Object value = v.isBoolean() ? (Object) v.booleanValue() : v.isNumber() ? number(v) : v.asText();
                return new Predicate.FactEquals(n.get("fact").asText(), value);
            case "fact.in":
                return new Predicate.FactIn(n.get("fact").asText(), strings(n.get("values")));
            case "fact.exists":
                return new Predicate.FactExists(n.get("fact").asText());
            case "fact.atLeast":
                return new Predicate.FactAtLeast(n.get("fact").asText(), number(n.get("min")));
            case "scope.includes":
                return new Predicate.ScopeIncludes(n.get("locator").asText());
            case "exception":
                return new Predicate.ExceptionClause(n.get("locator").asText(), predicate(n.get("unless")));
            default:
                throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
    }

    private static ObjectNode predicateDocument(Predicate p) {
        ObjectNode doc = JSON.createObjectNode();
        doc.put("schemaVersion", "predicate/1");
        doc.set("root", toNode(p));
        return doc;
    }

    /** The inverse of {@link #predicate(JsonNode)}; schemaVersion appears only at the top level. */
    private static ObjectNode toNode(Predicate p) {
        ObjectNode n = JSON.createObjectNode();
        if (p instanceof Predicate.All all) {
            n.put("op", "all");
            ArrayNode of = n.putArray("of");
            all.of().forEach(c -> of.add(toNode(c)));
        } else if (p instanceof Predicate.Any any) {
            n.put("op", "any");
            ArrayNode of = n.putArray("of");
            any.of().forEach(c -> of.add(toNode(c)));
        } else if (p instanceof Predicate.Not not) {
            n.put("op", "not");
            n.set("of", toNode(not.of()));
        } else if (p instanceof Predicate.FactEquals eq) {
            n.put("op", "fact.equals");
            n.put("fact", eq.fact());
            if (eq.value() instanceof Boolean b) {
                n.put("value", b);
            } else if (eq.value() instanceof BigDecimal d) {
                n.put("value", normalized(d));
            } else {
                n.put("value", (String) eq.value());
            }
        } else if (p instanceof Predicate.FactIn in) {
            n.put("op", "fact.in");
            n.put("fact", in.fact());
            n.set("values", stringArray(in.values()));
        } else if (p instanceof Predicate.FactExists ex) {
            n.put("op", "fact.exists");
            n.put("fact", ex.fact());
        } else if (p instanceof Predicate.FactAtLeast min) {
            n.put("op", "fact.atLeast");
            n.put("fact", min.fact());
            n.put("min", normalized(min.min()));
        } else if (p instanceof Predicate.ScopeIncludes scope) {
            n.put("op", "scope.includes");
            n.put("locator", scope.locator());
        } else if (p instanceof Predicate.ExceptionClause e) {
            n.put("op", "exception");
            n.put("locator", e.locator());
            n.set("unless", toNode(e.unless()));
        } else {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        return n;
    }

    private static BigDecimal normalized(BigDecimal d) {
        if (Math.abs((long) d.scale()) > MAX_NUMBER_SCALE) {
            throw new FailClosed(FailReason.SCHEMA_INVALID);
        }
        BigDecimal stripped = d.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
