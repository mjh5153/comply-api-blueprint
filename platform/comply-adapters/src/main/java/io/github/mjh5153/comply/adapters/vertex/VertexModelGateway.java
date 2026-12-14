package io.github.mjh5153.comply.adapters.vertex;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.inference.application.PromptTemplates;
import io.github.mjh5153.comply.inference.application.port.ModelGateway;
import io.github.mjh5153.comply.inference.domain.ModelCallException;
import io.github.mjh5153.comply.inference.domain.ModelRequest;
import io.github.mjh5153.comply.inference.domain.ModelResponse;
import io.github.mjh5153.comply.inference.domain.Rendered;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Calls generateContent with fixed instructions as the system instruction and the labelled untrusted JSON as the only
 * user part (ARCH-17, NORM-11). No tools are offered. The bearer is fetched per call from the injected supplier and is
 * never stored, logged or put in an exception (AGT-25, ARCH-16). Failures are typed and message-free (INV-20).
 */
@Implements({"GCP-07", "NORM-11", "AGT-25", "ARCH-16", "INV-20", "TF-04", "DEC-THINKING-TOKENS", "RGW-OPS-02"})
public final class VertexModelGateway implements ModelGateway {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final VertexTransport transport;
    private final Supplier<String> bearer;
    private final String project;
    private final String location;

    public VertexModelGateway(VertexTransport transport, Supplier<String> bearer, String project, String location) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.bearer = Objects.requireNonNull(bearer, "bearer");
        this.project = requireSegment(project, "project");
        this.location = requireSegment(location, "location");
    }

    @Override
    public ModelResponse invoke(ModelRequest request) {
        Rendered rendered = PromptTemplates.render(request.promptVersion(), request.inputJson());
        String path = "/v1/projects/" + project + "/locations/" + location + "/publishers/google/models/"
                + requireSegment(request.modelId(), "modelId") + ":generateContent";
        VertexTransport.Reply reply = transport.post(path, bearer.get(), body(rendered, request.maxOutputTokens()));
        if (reply.status() == 429) {
            throw new ModelCallException(ModelCallException.Kind.RATE_LIMITED, 429, providerStatus(reply.body()));
        }
        if (reply.status() < 200 || reply.status() > 299) {
            throw new ModelCallException(ModelCallException.Kind.UNAVAILABLE, reply.status(),
                    providerStatus(reply.body()));
        }
        return parse(reply.body());
    }

    static String body(Rendered rendered, int maxOutputTokens) {
        ObjectNode root = JSON.createObjectNode();
        root.putObject("systemInstruction").putArray("parts").addObject().put("text", rendered.instructions());
        ObjectNode user = root.putArray("contents").addObject();
        user.put("role", "user");
        user.putArray("parts").addObject().put("text", rendered.untrustedLabel() + "\n" + rendered.untrustedJson());
        ObjectNode config = root.putObject("generationConfig");
        config.put("responseMimeType", "application/json");
        config.put("maxOutputTokens", maxOutputTokens);
        config.put("temperature", 0);
        return root.toString();
    }

    /** Only error.status is read from a failed reply; the exception keeps it only if it is an enum name. */
    static String providerStatus(String body) {
        try {
            JsonNode status = JSON.readTree(body == null ? "" : body).path("error").path("status");
            return status.isTextual() ? status.asText() : null;
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return null;
        }
    }

    static ModelResponse parse(String body) {
        try {
            JsonNode root = JSON.readTree(body);
            JsonNode candidate = root.path("candidates").path(0);
            JsonNode text = candidate.path("content").path("parts").path(0).path("text");
            JsonNode usage = root.path("usageMetadata");
            if (!text.isTextual() || !"STOP".equals(candidate.path("finishReason").asText())
                    || !usage.path("promptTokenCount").canConvertToInt()
                    || !usage.path("candidatesTokenCount").canConvertToInt()
                    || !usage.path("promptTokenCount").isIntegralNumber()
                    || !usage.path("candidatesTokenCount").isIntegralNumber()) {
                throw new ModelCallException(ModelCallException.Kind.INVALID_RESPONSE);
            }
            JsonNode thoughts = usage.path("thoughtsTokenCount");
            if (!thoughts.isMissingNode() && !(thoughts.isIntegralNumber() && thoughts.canConvertToInt())) {
                throw new ModelCallException(ModelCallException.Kind.INVALID_RESPONSE);
            }
            return new ModelResponse(text.asText(), usage.path("promptTokenCount").asInt(),
                    usage.path("candidatesTokenCount").asInt(), thoughts.asInt(0));
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new ModelCallException(ModelCallException.Kind.INVALID_RESPONSE);
        }
    }

    private static String requireSegment(String value, String name) {
        if (value == null || !value.matches("[A-Za-z0-9._-]{1,128}")) {
            throw new IllegalArgumentException(name + " must be a plain path segment");
        }
        return value;
    }

    @Override
    public String toString() {
        return "VertexModelGateway[project=" + project + ", location=" + location + "]";
    }
}
