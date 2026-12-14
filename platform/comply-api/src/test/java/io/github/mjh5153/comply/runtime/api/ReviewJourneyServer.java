package io.github.mjh5153.comply.runtime.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.testing.ScriptedModelGateway;
import io.github.mjh5153.comply.adapters.jdbc.testing.ReviewSeeds;
import io.github.mjh5153.comply.inference.domain.AgentStage;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * The API the review journey (web/e2e-journey) runs against: one PostgreSQL container, the API under the test profile on
 * 127.0.0.1:8092 with AI proposals on and the model replaced by {@link ScriptedModelGateway} (no Vertex call), and a seed
 * endpoint on 127.0.0.1:8093. POST /drafts makes a fresh NIST draft and stages one AI proposal on it through the API's
 * own run endpoint, so the proposal is a real rule-proposal/1 record; it answers {"draftId", "proposalId"}. GET /health
 * answers 200 once both are up. Nothing binds beyond localhost and nothing leaves the machine.
 */
@Implements({"RGW-UX-04", "RGW-UX-05"})
public final class ReviewJourneyServer {
    static final int API_PORT = 8092;
    static final int SEED_PORT = 8093;
    static final String WEB_ORIGIN = "http://localhost:8082";
    private static final String API = "http://127.0.0.1:" + API_PORT;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SEEDER = TestTenantAuthenticator.tokenFor(ApiTestDatabase.OPERATOR_TENANT, "journey-seeder",
            "CATALOG_REVIEWER");

    private ReviewJourneyServer() {
    }

    public static void main(String[] args) throws Exception {
        ApiTestDatabase.DB.seedTenant(ApiTestDatabase.OPERATOR_TENANT, "ACTIVE");
        List<String> arguments = new ArrayList<>(List.of(
                "--server.port=" + API_PORT,
                "--server.address=127.0.0.1",
                "--COMPLY_MANAGEMENT_PORT=0",
                "--management.server.address=127.0.0.1",
                "--COMPLY_WEB_ORIGINS=" + WEB_ORIGIN,
                "--comply.ai.proposals.enabled=true", "--" + AiTestConfiguration.MODEL_ID,
                "--" + AiTestConfiguration.LOCATION, "--" + AiTestConfiguration.INPUT_RATE,
                "--" + AiTestConfiguration.OUTPUT_RATE));
        for (Map.Entry<String, Object> property : ApiTestDatabase.properties().entrySet()) {
            arguments.add("--" + property.getKey() + "=" + property.getValue());
        }
        ConfigurableApplicationContext api = new SpringApplicationBuilder(ComplyApiApplication.class,
                AiTestConfiguration.class)
                .profiles("test")
                .run(arguments.toArray(String[]::new));
        ScriptedModelGateway model = api.getBean(ScriptedModelGateway.class);
        ReviewSeeds seeds = new ReviewSeeds(ApiTestDatabase.DB);
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

        HttpServer seed = HttpServer.create(new InetSocketAddress("127.0.0.1", SEED_PORT), 0);
        seed.createContext("/health", exchange -> answer(exchange, 200, "{}"));
        seed.createContext("/drafts", exchange -> {
            if (!exchange.getRequestMethod().equals("POST")) {
                answer(exchange, 405, "{}");
                return;
            }
            try {
                answer(exchange, 200, seedDraft(seeds, model, client));
            } catch (IOException | RuntimeException e) {
                answer(exchange, 500, JSON.writeValueAsString(Map.of("error", e.toString())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                answer(exchange, 500, "{}");
            }
        });
        seed.start();
        System.out.println("Review journey API on " + API + ", seeds on http://127.0.0.1:" + SEED_PORT);

        CountDownLatch stopped = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            seed.stop(0);
            api.close();
            stopped.countDown();
        }, "journey-stop"));
        stopped.await();
    }

    /** One seed at a time: the scripted model answers in order, so two concurrent runs would take each other's answers. */
    private static synchronized String seedDraft(ReviewSeeds seeds, ScriptedModelGateway model, HttpClient client)
            throws IOException, InterruptedException {
        UUID draft = seeds.nistDraft().draftId();
        model.reset();
        model.answer(AgentStage.CHANGE_IMPACT, ScriptedModelGateway.impact("nist:ac-1", "NEW"))
                .answer(AgentStage.RULE_PROPOSAL, ScriptedModelGateway.proposal("nist:ac-1"))
                .answer(AgentStage.VERIFIER, ScriptedModelGateway.PASS);
        HttpResponse<String> run = client.send(HttpRequest.newBuilder(
                        URI.create(API + "/v1/admin/catalog-drafts/" + draft + "/ai-proposals"))
                .header("Authorization", "Bearer " + SEEDER)
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        JsonNode staged = JSON.readTree(run.body());
        if (run.statusCode() != 200 || !staged.path("state").asText().equals("STAGED")
                || staged.path("proposalIds").size() != 1) {
            throw new IllegalStateException("the AI run did not stage one proposal: " + run.statusCode());
        }
        return JSON.writeValueAsString(Map.of("draftId", draft.toString(),
                "proposalId", staged.get("proposalIds").get(0).asText()));
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
