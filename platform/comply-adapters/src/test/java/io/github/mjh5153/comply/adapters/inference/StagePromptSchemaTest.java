package io.github.mjh5153.comply.adapters.inference;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.PromptTemplates;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A live model only sees the prompt, so each stage's prompt carries the exact JSON Schema the safe-output gate
 * enforces (RGW-5 dev run: naming the schema alone failed closed as SCHEMA_INVALID). Read from the same files the
 * codec validates against, so the prompt and the gate cannot drift apart.
 */
@Implements({"AGT-23", "AGT-24", "RGW-API-09"})
class StagePromptSchemaTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<AgentStage, List<String>> SCHEMAS = Map.of(
            AgentStage.CHANGE_IMPACT, List.of("change-impact/1/change-impact.schema.json"),
            AgentStage.RULE_PROPOSAL, List.of("rule-proposal/1/rule-proposal.schema.json",
                    "predicate/1/predicate.schema.json"),
            AgentStage.VERIFIER, List.of("verifier-findings/1/verifier-findings.schema.json"));

    @Test
    @Tag("AGT-23")
    void AGT23_eachStagePromptCarriesTheExactSchemaTheGateEnforces() throws IOException {
        for (AgentStage stage : AgentStage.values()) {
            String instructions = PromptTemplates.render(stage.promptVersion(), "{}").instructions();
            for (String schema : SCHEMAS.get(stage)) {
                assertThat(instructions).as("%s carries %s", stage, schema).contains(minified(schema));
            }
        }
    }

    private static String minified(String schema) throws IOException {
        try (InputStream in = StagePromptSchemaTest.class.getResourceAsStream("/comply/schemas/" + schema)) {
            assertThat(in).as(schema).isNotNull();
            return JSON.writeValueAsString(JSON.readTree(in));
        }
    }

    @Test
    @Tag("RGW-API-09")
    void RGWAPI09_explanationV2CarriesTheExactExplanationSchemaAndV1StillRenders() throws IOException {
        String v2 = PromptTemplates.render("explanation.v2", "{}").instructions();
        assertThat(v2).contains(minified("explanation/1/explanation.schema.json"));
        for (String field : List.of("items", "ruleId", "summary", "citedLocators")) {
            assertThat(v2).as(field).contains("\"" + field + "\"");
        }
        assertThat(PromptTemplates.render("explanation.v1", "{}").instructions())
                .contains("Schema explanation/1").doesNotContain("citedLocators");
    }
}
