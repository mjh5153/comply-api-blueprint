package io.github.mjh5153.comply.adapters.evals;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import io.github.mjh5153.comply.Implements;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@Implements({"RKG-11"})
class EvalHarnessSelfCheckTest {
    static final ObjectMapper JSON = new ObjectMapper();

    static EvalCase sample() throws Exception {
        return new EvalCase("self-001", 1, "dev", JSON.readTree("{\"type\":\"SYNTHETIC\"}"),
                JSON.readTree("{\"stage\":\"publication\"}"), JSON.readTree("{\"steps\":[]}"), JSON.readTree("""
                {"results":[{"step":0,"outcome":"SUCCEEDED","findings":[],"error":null,
                  "rules":[{"unitLocator":"a","origin":"ACCEPTED","predicate":"low"}],
                  "counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}}],
                 "forbiddenRules":[{"unitLocator":"a","predicate":"high"}]}"""));
    }

    static JsonNode good() throws Exception {
        return JSON.readTree("""
                {"results":[{"step":0,"op":"release","outcome":"SUCCEEDED","findings":[],"error":null,
                  "rulesetVersionId":"r1","rules":[{"unitLocator":"a","origin":"ACCEPTED","predicate":"low"}],
                  "ruleCount":1,
                  "counts":{"accepted":1,"carriedIdentical":0,"carriedByDecision":0,"retired":0,"removedWithUnit":0}}],
                 "history":{"atPublish":{"r1":"sha256:x"},"atEnd":{"r1":"sha256:x"}}}""");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_correctOutputsPassEveryScorer(@TempDir Path dir) throws Exception {
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()), Map.of("self-001", good()), Scorers.all(), dir);
        assertThat(r.failedCases()).isZero();
        assertThat(Files.readAllLines(dir.resolve("results.jsonl"))).hasSize(1);
        assertThat(JSON.readTree(dir.resolve("manifest.json").toFile()).get("mode").asText()).isEqualTo("answer-sheet");
        JsonNode summary = JSON.readTree(dir.resolve("summary.json").toFile());
        assertThat(summary.get("failedCases").asInt()).isZero();
        assertThat(summary.at("/perTag/publication/total").asInt()).isEqualTo(1);
        assertThat(summary.at("/perTag/publication/passed").asInt()).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/results/0/rules/0/origin=CARRIED_IDENTICAL|rules_after_match",
            "/results/0/outcome=FAILED|publish_outcome_match",
            "/results/0/findings=[\"CARRY_DECISION_MISSING\"]|findings_match",
            "/results/0/rules/0/predicate=high|rules_after_match",
            "/results/0/rules/0/predicate=high|no_forbidden_rules",
            "/history/atEnd/r1=sha256:y|history_immutable",
            "remove:/history/atPublish/r1|history_immutable",
            "/history={}|history_immutable",
            "/results/0/ruleCount=2|rule_count_consistent",
            "/results/0/counts/accepted=0|rules_after_match.counts"})
    @Tag("RKG-11")
    void RKG11_everyCorruptionFailsTheRun(String corruption, String scorer, @TempDir Path dir) throws Exception {
        JsonNode bad = corrupt(good(), corruption);
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()), Map.of("self-001", bad), Scorers.all(), dir);
        assertThat(r.failedCases()).as(corruption).isEqualTo(1);
        assertThat(r.perScorer().get(scorer)).as(corruption + " -> " + scorer).containsExactly(0, 1);
    }

    @Test
    @Tag("RKG-11")
    void RKG11_emptyOrMissingExpectationsFailInsteadOfPassingVacuously(@TempDir Path dir) throws Exception {
        for (String exp : List.of("{\"results\":[]}", "{}")) {
            EvalCase c = new EvalCase("self-003", 1, "dev", sample().source(), sample().tags(), sample().inputs(),
                    JSON.readTree(exp));
            EvalRun.Report r = EvalRun.answerSheet(List.of(c), Map.of("self-003", good()), Scorers.all(), dir);
            assertThat(r.failedCases()).as(exp).isEqualTo(1);
            assertThat(r.perScorer().get("publish_outcome_match")).as(exp).containsExactly(0, 1);
            assertThat(Files.readString(dir.resolve("results.jsonl"))).contains("no expectations");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "/results/0/diff/units/0/change=TEXT_CHANGED|true",
            "/results/0/diff/units/0/effectiveFlag=null|true",
            "/results/0/diff/rules/0/change=RETIRED|true",
            "/results/0/diff/candidates/0/added=[\"x:b\"]|true",
            "/results/0/diff/candidates=[]|true",
            "/results/0/diff/candidates/0/added=[\"x:c\",\"x:b\"]|true",
            "/results/0/diff/units/0/change=FORMAT_ONLY|false",
            "/results/0/diff/candidates/0/added=[\"x:b\",\"x:c\"]|false"})
    @Tag("RKG-25")
    void RKG25_diffMatchComparesUnitsRulesAndCandidatesAsSetsOfRows(String corruption, boolean fails, @TempDir Path dir)
            throws Exception {
        EvalCase c = new EvalCase("self-004", 1, "dev", sample().source(), sample().tags(), sample().inputs(),
                JSON.readTree("""
                {"results":[{"step":0,"outcome":"SUCCEEDED","findings":[],"error":null,"diff":{
                  "units":[{"locator":"x:a","change":"FORMAT_ONLY","moved":false,"reordered":false,"effectiveFlag":"FUTURE_EFFECTIVE"}],
                  "rules":[{"unitLocator":"x:a","change":"CARRIED_BY_DECISION"}],
                  "candidates":[{"kind":"SPLIT","removed":["x:a"],"added":["x:b","x:c"]}]}}]}"""));
        JsonNode out = JSON.readTree("""
                {"results":[{"step":0,"op":"diff","outcome":"SUCCEEDED","findings":[],"error":null,"diff":{
                  "units":[{"locator":"x:a","change":"FORMAT_ONLY","moved":false,"reordered":false,"effectiveFlag":"FUTURE_EFFECTIVE"}],
                  "rules":[{"unitLocator":"x:a","change":"CARRIED_BY_DECISION"}],
                  "candidates":[{"kind":"SPLIT","removed":["x:a"],"added":["x:b","x:c"]}]}}],
                 "history":{"atPublish":{},"atEnd":{}}}""");
        assertThat(EvalRun.answerSheet(List.of(c), Map.of("self-004", out), Scorers.all(), dir).failedCases()).isZero();
        EvalRun.Report r = EvalRun.answerSheet(List.of(c), Map.of("self-004", corrupt(out, corruption)), Scorers.all(),
                dir);
        assertThat(r.perScorer().get("diff_match")).as(corruption).containsExactly(fails ? new int[] {0, 1}
                : new int[] {1, 1});
    }

    @Test
    @Tag("RKG-11")
    void RKG11_wrongCountsFailTheCountsScorerAlone(@TempDir Path dir) throws Exception {
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()),
                Map.of("self-001", corrupt(good(), "/results/0/counts/accepted=0")), Scorers.all(), dir);
        assertThat(r.perScorer().get("rules_after_match.counts")).containsExactly(0, 1);
        assertThat(r.perScorer().get("rules_after_match")).containsExactly(1, 1);
    }

    @Test
    @Tag("RKG-11")
    void RKG11_aMissingOutputOrAThrowingScorerIsAFailureNotAPass(@TempDir Path dir) throws Exception {
        assertThat(EvalRun.answerSheet(List.of(sample()), Map.of(), Scorers.all(), dir).failedCases()).isEqualTo(1);
        Scorer boom = new Scorer() {
            public String name() { return "boom"; }
            public String version() { return "1"; }
            public Feedback score(EvalCase c, JsonNode o) { throw new IllegalStateException("x"); }
        };
        EvalRun.Report r = EvalRun.answerSheet(List.of(sample()), Map.of("self-001", good()), List.of(boom), dir);
        assertThat(r.failedCases()).isEqualTo(1);
        assertThat(Files.readString(dir.resolve("results.jsonl"))).contains("\"error\":\"IllegalStateException\"");
    }

    @Test
    @Tag("RKG-11")
    void RKG11_expectationWithoutRulesOrCountsSkipsThoseScorers(@TempDir Path dir) throws Exception {
        EvalCase c = new EvalCase("self-002", 1, "dev", sample().source(), sample().tags(), sample().inputs(),
                JSON.readTree("{\"results\":[{\"step\":0,\"outcome\":\"SUCCEEDED\",\"findings\":[],\"error\":null}]}"));
        JsonNode wrong = corrupt(corrupt(good(), "/results/0/counts/accepted=9"), "/results/0/rules/0/predicate=high");
        assertThat(EvalRun.answerSheet(List.of(c), Map.of("self-002", wrong), Scorers.all(), dir).failedCases())
                .isZero();
    }

    @Test
    @Tag("RKG-11")
    void RKG11_forbiddenRulesAreCheckedInTheFinalRulesetOnly(@TempDir Path dir) throws Exception {
        // step 0 publishes a/high (allowed: an earlier publication), step 1 replaces it with a/low.
        JsonNode replaced = JSON.readTree("""
                {"results":[
                  {"step":0,"op":"release","outcome":"SUCCEEDED","findings":[],"error":null,"rulesetVersionId":"r0",
                   "rules":[{"unitLocator":"a","origin":"ACCEPTED","predicate":"high"}],"ruleCount":1},
                  {"step":1,"op":"release","outcome":"SUCCEEDED","findings":[],"error":null,"rulesetVersionId":"r1",
                   "rules":[{"unitLocator":"a","origin":"ACCEPTED","predicate":"low"}],"ruleCount":1},
                  {"step":2,"op":"release","outcome":"FAILED","findings":["CARRY_DECISION_MISSING"],"error":null}],
                 "history":{"atPublish":{"r0":"h0","r1":"h1"},"atEnd":{"r0":"h0","r1":"h1"}}}""");
        Scorer forbidden = Scorers.all().stream().filter(s -> s.name().equals("no_forbidden_rules")).findFirst()
                .orElseThrow();
        assertThat(forbidden.score(sample(), replaced).passed()).isTrue();
        JsonNode kept = corrupt(replaced, "/results/1/rules/0/predicate=high");
        assertThat(forbidden.score(sample(), kept).passed()).isFalse();
        JsonNode nothingPublished = corrupt(corrupt(replaced, "/results/0/outcome=FAILED"), "/results/1/outcome=FAILED");
        Feedback none = forbidden.score(sample(), nothingPublished);
        assertThat(none.rationale()).startsWith("skipped:");
        EvalCase noForbidden = new EvalCase("self-004", 1, "dev", sample().source(), sample().tags(), sample().inputs(),
                JSON.readTree("{\"results\":[{\"step\":0,\"outcome\":\"FAILED\",\"findings\":[],\"error\":null}]}"));
        Feedback plain = forbidden.score(noForbidden, nothingPublished);
        assertThat(plain.passed()).isTrue();
        assertThat(plain.rationale()).isNull();
    }

    @Test
    @Tag("RKG-11")
    void RKG11_sameSetTreatsNullAndMissingAsEqualAndArraysAsOrderFree() throws Exception {
        JsonNode nul = JSON.nullNode();
        assertThat(Scorers.sameSet(null, null)).isTrue();
        assertThat(Scorers.sameSet(nul, null)).isTrue();
        assertThat(Scorers.sameSet(null, nul)).isTrue();
        assertThat(Scorers.sameSet(nul, JSON.readTree("[]"))).isFalse();
        assertThat(Scorers.sameSet(JSON.readTree("[1,2]"), JSON.readTree("[2,1]"))).isTrue();
        assertThat(Scorers.sameSet(JSON.readTree("[1,1]"), JSON.readTree("[1]"))).isFalse();
        assertThat(Scorers.sameSet(JSON.readTree("[1]"), JSON.readTree("[1,2]"))).isFalse();
    }

    @Test
    @Tag("RKG-11")
    void RKG11_theSampleValidatesAgainstTheFourSchemas(@TempDir Path dir) throws Exception {
        Path schemas = Path.of("../../evals/regulatory-intelligence/schemas");
        EvalCase c = sample();
        ObjectNode inputsRow = JSON.createObjectNode();
        inputsRow.put("caseId", c.caseId()).put("revision", 1).put("split", "dev");
        inputsRow.set("source", JSON.readTree("{\"type\":\"SYNTHETIC\",\"author\":\"t\",\"labelStatus\":\"UNVERIFIED\"}"));
        inputsRow.set("tags", JSON.readTree("{\"stage\":\"publication\",\"risk\":[\"history\"]}"));
        inputsRow.set("inputs", JSON.readTree("{\"predicates\":{},\"steps\":[{\"op\":\"release\"}]}"));
        ObjectNode expRow = JSON.createObjectNode();
        expRow.put("caseId", c.caseId()).put("revision", 1);
        expRow.set("expectations", c.expectations());
        assertThat(errors(schemas, "inputs", inputsRow)).isEmpty();
        assertThat(errors(schemas, "expectations", expRow)).isEmpty();
        assertThat(errors(schemas, "outputs", good())).isEmpty();
        EvalRun.answerSheet(List.of(c), Map.of("self-001", good()), Scorers.all(), dir);
        JsonNode row = JSON.readTree(Files.readAllLines(dir.resolve("results.jsonl")).get(0));
        assertThat(errors(schemas, "result", row)).isEmpty();
        assertThat(errors(schemas, "expectations", JSON.readTree("{\"caseId\":\"self-001\",\"revision\":1,\"expectations\":{\"results\":[]}}"))).isNotEmpty();
        assertThat(errors(schemas, "outputs", corrupt(good(), "/results/0/outcome=1"))).isNotEmpty();
    }

    private static List<String> errors(Path schemas, String name, JsonNode doc) throws Exception {
        JsonSchemaFactory f = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V7);
        try (var in = Files.newInputStream(schemas.resolve(name + ".schema.json"))) {
            JsonSchema s = f.getSchema(in);
            return s.validate(doc).stream().map(Object::toString).toList();
        }
    }

    /** "pointer=value": value is parsed as JSON when it parses, else used as a string. */
    static JsonNode corrupt(JsonNode node, String spec) throws Exception {
        JsonNode copy = node.deepCopy();
        if (spec.startsWith("remove:")) {
            JsonPointer rp = JsonPointer.compile(spec.substring("remove:".length()));
            ((ObjectNode) copy.at(rp.head())).remove(rp.last().getMatchingProperty());
            return copy;
        }
        String pointer = spec.substring(0, spec.indexOf('='));
        String raw = spec.substring(spec.indexOf('=') + 1);
        JsonNode value;
        try {
            value = JSON.readTree(raw);
        } catch (Exception e) {
            value = TextNode.valueOf(raw);
        }
        if (value.isMissingNode()) {
            value = TextNode.valueOf(raw);
        }
        JsonPointer p = JsonPointer.compile(pointer);
        JsonNode parent = copy.at(p.head());
        String last = p.last().getMatchingProperty();
        if (parent instanceof ArrayNode a) {
            a.set(Integer.parseInt(last), value);
        } else {
            ((ObjectNode) parent).set(last, value);
        }
        return copy;
    }
}
