package io.github.mjh5153.comply.runtime.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.inference.testing.ScriptedModelGateway;
import java.io.IOException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Replaces the model with a script. No network (TEST-04). Also holds the HTTP helpers the AI ITs share. */
@TestConfiguration(proxyBeanMethods = false)
@Implements({"TEST-04"})
class AiTestConfiguration {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Bean
    @Primary
    ScriptedModelGateway scriptedModelGateway() {
        return new ScriptedModelGateway();
    }

    /** AI on needs a model id, a location and both rates (RGW-API-12); these are test values, never priced. */
    static final String MODEL_ID = "comply.ai.vertex.model-id=test-model";
    static final String LOCATION = "comply.ai.vertex.location=test-location";
    static final String INPUT_RATE = "comply.ai.cost.input-micros-per-1k=300";
    static final String OUTPUT_RATE = "comply.ai.cost.output-micros-per-1k=2500";

    static ResponseEntity<String> exchange(TestRestTemplate http, HttpMethod method, String path, String token,
            String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange("/v1/admin/catalog-drafts/" + path, method, new HttpEntity<>(json, headers), String.class);
    }

    /** AdminCatalogApiIT.assertProblem takes a JsonNode body; the AI ITs read bodies as text. */
    static void assertProblem(ResponseEntity<String> response, int status, String code) {
        AdminCatalogApiIT.assertProblem(
                ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders()).body(json(response)),
                status, code);
    }

    static JsonNode json(ResponseEntity<String> response) {
        try {
            return JSON.readTree(response.getBody());
        } catch (IOException e) {
            throw new AssertionError("the response body is not JSON", e);
        }
    }
}
