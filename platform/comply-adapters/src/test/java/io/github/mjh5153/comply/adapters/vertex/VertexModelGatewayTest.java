package io.github.mjh5153.comply.adapters.vertex;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.fetch.VertexHttpTransport;
import io.github.mjh5153.comply.inference.application.PromptTemplates;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.inference.domain.Rendered;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Implements({"AGT-25", "ARCH-16", "INV-20", "NORM-11", "GCP-07", "DEC-THINKING-TOKENS", "RGW-OPS-02"})
class VertexModelGatewayTest {
    static final String PATH = "/v1/projects/p-1/locations/us-central1/publishers/google/models/model-x:generateContent";
    static final String INPUT = "{\"units\":[{\"locator\":\"nist:ac-1\"}]}";
    WireMockServer server;

    @BeforeEach
    void start() {
        server = new WireMockServer(options().dynamicPort().bindAddress("127.0.0.1"));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    VertexModelGateway gateway(Supplier<String> bearer, Duration timeout) {
        return gateway(server.port(), bearer, timeout);
    }

    static VertexModelGateway gateway(int port, Supplier<String> bearer, Duration timeout) {
        return new VertexModelGateway(new VertexHttpTransport("http://127.0.0.1:" + port, timeout), bearer, "p-1",
                "us-central1");
    }

    static ModelRequest request() {
        return new ModelRequest("change-impact.v3", "model-x", INPUT, 2048);
    }

    static String reply(String text, int in, int out) {
        return "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{\"text\":"
                + new ObjectMapper().valueToTree(text) + "}]},\"finishReason\":\"STOP\"}],"
                + "\"usageMetadata\":{\"promptTokenCount\":" + in + ",\"candidatesTokenCount\":" + out + "}}";
    }

    @Test
    @Tag("NORM-11")
    @Tag("GCP-07")
    void NORM11_GCP07_aStructuredRequestReturnsTheModelJsonAndTokenUsage() throws Exception {
        server.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(reply("{\"ok\":true}", 321, 45))));

        ModelResponse response = gateway(() -> "t1", Duration.ofSeconds(5)).invoke(request());

        assertThat(response.outputJson()).isEqualTo("{\"ok\":true}");
        assertThat(response.inputTokens()).isEqualTo(321);
        assertThat(response.outputTokens()).isEqualTo(45);
        JsonNode sent = new ObjectMapper().readTree(server.getAllServeEvents().get(0).getRequest().getBodyAsString());
        Rendered rendered = PromptTemplates.render("change-impact.v3", INPUT);
        assertThat(sent.at("/systemInstruction/parts/0/text").asText()).isEqualTo(rendered.instructions());
        assertThat(sent.at("/contents/0/role").asText()).isEqualTo("user");
        assertThat(sent.at("/contents/0/parts/0/text").asText())
                .isEqualTo(rendered.untrustedLabel() + "\n" + rendered.untrustedJson());
        assertThat(sent.at("/systemInstruction/parts/0/text").asText()).doesNotContain(INPUT);
        assertThat(sent.at("/generationConfig/responseMimeType").asText()).isEqualTo("application/json");
        assertThat(sent.at("/generationConfig/maxOutputTokens").asInt()).isEqualTo(2048);
        assertThat(sent.at("/generationConfig/temperature").asDouble()).isZero();
        assertThat(sent.has("tools")).as("the model is never offered tools").isFalse();
    }

    @Test
    @Tag("AGT-25")
    @Tag("ARCH-16")
    void AGT25_ARCH16_theBearerComesFromAnInjectedSupplierAndIsNeverLogged() {
        server.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(reply("{}", 1, 1))));
        String first = "tok" + "-" + "a".repeat(20);
        String second = "tok" + "-" + "b".repeat(20);
        Deque<String> tokens = new ArrayDeque<>(List.of(first, second));
        VertexModelGateway gateway = gateway(tokens::remove, Duration.ofSeconds(5));

        gateway.invoke(request());
        gateway.invoke(request());

        assertThat(server.getAllServeEvents()).extracting(e -> e.getRequest().getHeader("Authorization"))
                .containsExactlyInAnyOrder("Bearer " + first, "Bearer " + second);
        assertThat(tokens).as("the supplier is asked once per call, so a rotated token is used").isEmpty();
        assertThat(gateway.toString()).doesNotContain(first).doesNotContain(second);

        server.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(401).withBody("denied " + first)));
        ModelCallException failure = catchThrowableOfType(ModelCallException.class,
                () -> gateway(() -> first, Duration.ofSeconds(5)).invoke(request()));
        assertThat(failure.getMessage()).isNull();
        assertThat(failure.getCause()).isNull();
        assertThat(failure.toString()).doesNotContain(first);

        for (Class<?> type : List.of(VertexModelGateway.class, VertexHttpTransport.class, AdcBearer.class)) {
            assertThat(type.getDeclaredFields()).as(type.getSimpleName() + " has no logger")
                    .noneMatch(f -> f.getType().getName().startsWith("org.slf4j"));
            assertThat(type.getDeclaredFields()).as(type.getSimpleName() + " holds no token")
                    .noneMatch(f -> f.getType() == String.class && f.getName().toLowerCase(Locale.ROOT).contains("token"));
        }
        assertThat(Arrays.stream(VertexModelGateway.class.getConstructors())
                .flatMap(c -> Arrays.stream(c.getParameterTypes())))
                .as("no tenant, principal or credential type reaches the gateway")
                .noneMatch(t -> t.getName().contains("Tenant") || t.getName().contains("Principal")
                        || t.getName().contains("Credentials"));
    }

    @Test
    @Tag("INV-20")
    void INV20_rateLimitServerErrorTimeoutAndOversizeBecomeTypedFailures() {
        Map<ResponseDefinitionBuilder, ModelCallException.Kind> cases = new LinkedHashMap<>();
        cases.put(aResponse().withStatus(429), ModelCallException.Kind.RATE_LIMITED);
        cases.put(aResponse().withStatus(503), ModelCallException.Kind.UNAVAILABLE);
        cases.put(aResponse().withStatus(400), ModelCallException.Kind.UNAVAILABLE);
        cases.put(okJson(reply("{}", 1, 1)).withFixedDelay(1500), ModelCallException.Kind.TIMEOUT);
        cases.put(okJson("x".repeat(VertexTransport.MAX_RESPONSE_BYTES + 1)), ModelCallException.Kind.OVERSIZE);
        cases.put(okJson("{\"candidates\":[]}"), ModelCallException.Kind.INVALID_RESPONSE);
        cases.put(okJson("not json"), ModelCallException.Kind.INVALID_RESPONSE);
        cases.put(okJson(reply("{}", 1, 1).replace("\"STOP\"", "\"MAX_TOKENS\"")),
                ModelCallException.Kind.INVALID_RESPONSE);
        cases.put(okJson(reply("{}", 1, 1).replace(",\"usageMetadata\":{\"promptTokenCount\":1,"
                + "\"candidatesTokenCount\":1}", "")), ModelCallException.Kind.INVALID_RESPONSE);

        cases.forEach((response, kind) -> {
            server.resetAll();
            server.stubFor(post(urlPathEqualTo(PATH)).willReturn(response));
            assertThatThrownBy(() -> gateway(() -> "t", Duration.ofMillis(500)).invoke(request()))
                    .isInstanceOfSatisfying(ModelCallException.class, e -> assertThat(e.kind()).isEqualTo(kind));
        });

        int closedPort = server.port();
        server.stop();
        assertThatThrownBy(() -> gateway(closedPort, () -> "t", Duration.ofMillis(500)).invoke(request()))
                .as("a refused connection")
                .isInstanceOfSatisfying(ModelCallException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelCallException.Kind.UNAVAILABLE));
        server.start();
        assertThatThrownBy(() -> new UnconfiguredModelGateway().invoke(request()))
                .isInstanceOfSatisfying(ModelCallException.class,
                        e -> assertThat(e.kind()).isEqualTo(ModelCallException.Kind.UNAVAILABLE));
        assertThatThrownBy(() -> new VertexHttpTransport("http://example.invalid", Duration.ofSeconds(1)))
                .as("plain HTTP is allowed for loopback only").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("GCP-07")
    void GCP07_aRegionUsesItsRegionalHostAndGlobalUsesTheGlobalHost() {
        assertThat(VertexHttpTransport.forLocation("us-central1", Duration.ofSeconds(1)))
                .hasToString("VertexHttpTransport[host=us-central1-aiplatform.googleapis.com]");
        assertThat(VertexHttpTransport.forLocation("global", Duration.ofSeconds(1)))
                .as("Gemini 3.x models are served only on the global endpoint")
                .hasToString("VertexHttpTransport[host=aiplatform.googleapis.com]");
        assertThatThrownBy(() -> VertexHttpTransport.forLocation("evil.example/x", Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @Tag("DEC-THINKING-TOKENS")
    void DECTHINKINGTOKENS_readsThoughtsTokenCount() {
        String base = reply("{}", 5, 6);
        String usage = "\"candidatesTokenCount\":6";
        server.stubFor(post(urlPathEqualTo(PATH))
                .willReturn(okJson(base.replace(usage, usage + ",\"thoughtsTokenCount\":7"))));
        ModelResponse withThoughts = gateway(() -> "t", Duration.ofSeconds(5)).invoke(request());
        assertThat(withThoughts.thinkingTokens()).isEqualTo(7);
        assertThat(withThoughts.outputTokens()).isEqualTo(6);
        assertThat(withThoughts.billableOutputTokens()).isEqualTo(13);

        server.resetAll();
        server.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(base)));
        assertThat(gateway(() -> "t", Duration.ofSeconds(5)).invoke(request()).thinkingTokens()).isZero();

        for (String bad : List.of("\"x\"", "1.5", "-1", "3000000000", "null")) {
            server.resetAll();
            server.stubFor(post(urlPathEqualTo(PATH))
                    .willReturn(okJson(base.replace(usage, usage + ",\"thoughtsTokenCount\":" + bad))));
            assertThatThrownBy(() -> gateway(() -> "t", Duration.ofSeconds(5)).invoke(request())).as(bad)
                    .isInstanceOfSatisfying(ModelCallException.class,
                            e -> assertThat(e.kind()).isEqualTo(ModelCallException.Kind.INVALID_RESPONSE));
        }
    }

    @Test
    @Tag("RGW-OPS-02")
    void RGWOPS02_aFailedReplyCarriesItsStatusAndProviderCodeButNoReplyText() {
        String secret = "leak" + "-" + "z".repeat(16);
        server.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(404).withBody(
                "{\"error\":{\"code\":404,\"message\":\"" + secret + "\",\"status\":\"NOT_FOUND\"}}")));

        ModelCallException failure = catchThrowableOfType(ModelCallException.class,
                () -> gateway(() -> "t", Duration.ofSeconds(5)).invoke(request()));

        assertThat(failure.kind()).isEqualTo(ModelCallException.Kind.UNAVAILABLE);
        assertThat(failure.httpStatus()).isEqualTo(404);
        assertThat(failure.providerStatus()).isEqualTo("NOT_FOUND");
        assertThat(failure.getMessage()).isNull();
        assertThat(failure.toString()).doesNotContain(secret);
    }

    @Test
    @Tag("RGW-OPS-02")
    void RGWOPS02_aProviderCodeThatIsNotAnEnumNameOrIsMissingIsUnknown() {
        Map<String, String> bodies = new LinkedHashMap<>();
        bodies.put("{\"error\":{\"status\":\"not found: secret text\"}}", "UNKNOWN");
        bodies.put("{\"error\":{\"status\":42}}", "UNKNOWN");
        bodies.put("not json", "UNKNOWN");
        bodies.put("", "UNKNOWN");
        bodies.put("{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\"}}", "RESOURCE_EXHAUSTED");
        for (Map.Entry<String, String> body : bodies.entrySet()) {
            server.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(500).withBody(body.getKey())));
            ModelCallException failure = catchThrowableOfType(ModelCallException.class,
                    () -> gateway(() -> "t", Duration.ofSeconds(5)).invoke(request()));
            assertThat(failure.httpStatus()).as(body.getKey()).isEqualTo(500);
            assertThat(failure.providerStatus()).as(body.getKey()).isEqualTo(body.getValue());
        }
    }
}
