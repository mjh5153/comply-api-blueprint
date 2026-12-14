package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.testing.ScriptedModelGateway;
import io.github.mjh5153.comply.adapters.jdbc.testing.PostgresTestDatabase;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"comply.ai.proposals.enabled=true", AiTestConfiguration.MODEL_ID,
                AiTestConfiguration.LOCATION, AiTestConfiguration.INPUT_RATE, AiTestConfiguration.OUTPUT_RATE})
@ActiveProfiles("test")
@AutoConfigureObservability
@ExtendWith(OutputCaptureExtension.class)
@Import({AiTestConfiguration.class, AgentObservabilityIT.Probe.class})
@Implements({"OBS-14", "OBS-26", "OBS-27", "DATA-32"})
class AgentObservabilityIT {
    static final PostgresTestDatabase DB = ApiTestDatabase.DB;
    static final ReviewSeeds SEEDS = new ReviewSeeds(DB);
    static final TenantId OPERATOR = ApiTestDatabase.OPERATOR_TENANT;
    static final ObjectMapper JSON = new ObjectMapper();
    static final String REVIEWER = TestTenantAuthenticator.tokenFor(OPERATOR, "agent-obs-reviewer", "CATALOG_REVIEWER");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Probe {
        static final List<Map<String, String>> stopped = new CopyOnWriteArrayList<>();

        @Bean
        ObservationHandler<Observation.Context> agentRunRecorder() {
            return new ObservationHandler<>() {
                @Override
                public boolean supportsContext(Observation.Context context) {
                    return "comply.agent.run".equals(context.getName());
                }

                @Override
                public void onStop(Observation.Context context) {
                    Map<String, String> keys = new LinkedHashMap<>();
                    context.getAllKeyValues().forEach(kv -> keys.put(kv.getKey(), kv.getValue()));
                    stopped.add(keys);
                }
            };
        }
    }

    @Autowired
    TestRestTemplate http;
    @Autowired
    ScriptedModelGateway model;
    @Autowired
    MeterRegistry meters;

    @BeforeEach
    void resetModel() {
        model.reset();
        Probe.stopped.clear();
    }

    ResponseEntity<String> exchange(HttpMethod method, String path, String token, String json) {
        return AiTestConfiguration.exchange(http, method, path, token, json);
    }

    static List<JsonNode> agentLines(CapturedOutput output, int from) throws IOException {
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                JsonNode json = JSON.readTree(line);
                if ("agent_boundary".equals(json.path("event").asText())) {
                    lines.add(json);
                }
            }
        }
        return lines;
    }

    /** The purpose register's log allow-list, parsed from the YAML as ObservabilityIT does (no copy of the list). */
    @SuppressWarnings("unchecked")
    static Set<String> registerLogAttributes() throws IOException {
        Map<String, Object> register = new Yaml().load(
                Files.readString(Path.of("..", "data-dictionary", "purpose-register.yaml")));
        Set<String> allowed = Set.copyOf((List<String>) register.get("logAttributes"));
        assertThat(allowed).as("allow-list parsed from the register").contains("@timestamp", "event", "error_type");
        return allowed;
    }

    static void assertKeysInRegister(JsonNode line, Set<String> registered) {
        line.fieldNames().forEachRemaining(name -> assertThat(registered).as("log attribute %s in %s", name, line)
                .contains(name));
    }

    @Test
    @Tag("OBS-14")
    @Tag("OBS-26")
    void OBS14_OBS26_modelCallMetricsPerStageAndOneInferenceRecordPerCall() {
        UUID draft = SEEDS.nistDraft().draftId();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.PASS);
        double before = meters.counter("comply.agent.model.calls", "stage", "verifier", "outcome", "succeeded").count();
        exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null);

        for (String stage : List.of("change_impact", "rule_proposal", "verifier")) {
            assertThat(meters.get("comply.agent.model.calls").tags("stage", stage, "outcome", "succeeded").counter()
                    .count()).as(stage).isGreaterThanOrEqualTo(1);
            assertThat(meters.get("comply.agent.model.latency").tag("stage", stage).timer().count()).as(stage)
                    .isGreaterThanOrEqualTo(1);
            assertThat(meters.get("comply.agent.model.tokens").tags("stage", stage, "direction", "input").counter()
                    .count()).as(stage).isGreaterThanOrEqualTo(100);
            assertThat(meters.get("comply.agent.model.tokens").tags("stage", stage, "direction", "output").counter()
                    .count()).as(stage).isGreaterThanOrEqualTo(50);
            assertThat(meters.get("comply.agent.model.cost").tag("stage", stage).counter().count()).as(stage)
                    .isGreaterThanOrEqualTo(155);
        }
        assertThat(meters.counter("comply.agent.model.calls", "stage", "verifier", "outcome", "succeeded").count())
                .isEqualTo(before + 1);
        assertThat(meters.get("comply.agent.runs").tags("outcome", "staged", "reason", "none").counter().count())
                .isGreaterThanOrEqualTo(1);
        // one inference record per model call (OBS-26)
        assertThat(DB.admin().sql("SELECT count(*) FROM comply.inference_run i JOIN comply.agent_run r "
                        + "ON r.agent_run_id = i.agent_run_id WHERE r.draft_id = :d")
                .param("d", draft).query(Integer.class).single()).isEqualTo(model.requests().size()).isEqualTo(3);
        assertThat(Probe.stopped).anySatisfy(keys -> assertThat(keys).containsEntry("outcome", "staged"));
    }

    @Test
    @Tag("OBS-27")
    @Tag("DATA-32")
    void OBS27_DATA32_everyTrustBoundaryIsLoggedWithoutPromptsOutputsOrSecrets(CapturedOutput output)
            throws IOException {
        UUID draft = SEEDS.nistDraft().draftId();
        String marker = "verbatim-proposal-marker";
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL,
                        ScriptedModelGateway.proposal("nist:ac-1").replace("\"ambiguities\":[]",
                                "\"ambiguities\":[\"" + marker + "\"]"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.PASS);
        int from = output.getOut().length();
        JsonNode started = JSON.readTree(exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null).getBody());
        String proposalId = started.get("proposalIds").get(0).asText();
        exchange(HttpMethod.POST, draft + "/ai-proposals/" + proposalId + "/accept", REVIEWER,
                AdminAiProposalApiIT.ACCEPT);

        List<JsonNode> lines = agentLines(output, from);
        assertThat(lines).extracting(l -> l.get("boundary").asText()).contains("MODEL_CALL_OUT", "MODEL_CALL_BACK",
                "TOOL_CALL", "SAFE_OUTPUT", "STAGING", "HUMAN_DECISION");
        Set<String> allowed = Set.of("boundary", "agent_run_id", "draft_id", "stage", "proposal_id", "input_hash",
                "output_hash", "input_tokens", "output_tokens", "outcome", "reason");
        // The standard fields the JSON encoder adds to every line (see comply/logback-json.xml); none carries content.
        Set<String> standard = Set.of("@timestamp", "message", "logger_name", "level", "event", "trace_id", "span_id",
                "service");
        for (JsonNode line : lines) {
            line.fieldNames().forEachRemaining(name -> {
                if (!standard.contains(name)) {
                    assertThat(allowed).as(name).contains(name);
                }
            });
        }
        String logged = output.getOut().substring(from);
        assertThat(logged).doesNotContain(marker).doesNotContain("fact.equals").doesNotContain("Bearer ")
                .doesNotContain(REVIEWER);
        // every key of every agent_boundary line is declared in the purpose register's logAttributes (DATA-32)
        Set<String> registered = registerLogAttributes();
        for (JsonNode line : lines) {
            assertKeysInRegister(line, registered);
        }
    }

    @Test
    @Tag("OBS-27")
    @Tag("DATA-32")
    void OBS27_DATA32_anUnexpectedFailureIsAGenericProblemLoggedByClassNameOnly(CapturedOutput output)
            throws IOException {
        UUID draft = SEEDS.nistDraft().draftId();
        String marker = "unexpected-failure-marker-7f3a";
        model.answer(AgentStage.CHANGE_IMPACT, new IllegalStateException(marker));
        int from = output.getOut().length();
        ResponseEntity<String> response = exchange(HttpMethod.POST, draft + "/ai-proposals", REVIEWER, null);

        AiTestConfiguration.assertProblem(response, 503, "UNAVAILABLE");
        assertThat(response.getBody()).doesNotContain(marker).doesNotContain("IllegalStateException");
        String logged = output.getOut().substring(from);
        assertThat(logged).doesNotContain(marker);

        Set<String> registered = registerLogAttributes();
        List<JsonNode> errors = new ArrayList<>();
        for (String text : logged.split("\\R")) {
            if (text.startsWith("{")) {
                JsonNode line = JSON.readTree(text);
                if ("ai_proposal_error".equals(line.path("event").asText())) {
                    errors.add(line);
                }
            }
        }
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0).path("error_type").asText()).isEqualTo("IllegalStateException");
        assertKeysInRegister(errors.get(0), registered);
        assertThat(errors.get(0).has("exception_class")).isFalse();
    }
}
