package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** A fresh ACTIVE tenant with one context and one scope made through the API, able to accept one scan. */
final class ScanIntake {
    final TenantId id = TenantId.of(UUID.randomUUID().toString());
    final String token;
    private final TestRestTemplate http;
    private final String contextId;
    private final String scopeId;

    ScanIntake(TestRestTemplate http) {
        this.http = http;
        ApiTestDatabase.DB.seedTenant(id, "ACTIVE");
        token = TestTenantAuthenticator.tokenFor(id, "alice");
        String observedAt = ContextScopeApiIT.observed();
        contextId = created(ContextScopeApiIT.CONTEXTS, "{\"assertions\":["
                + ContextScopeApiIT.assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", observedAt)
                + "," + ContextScopeApiIT.assertion("hipaa.entity_type",
                        "{\"state\":\"KNOWN\",\"value\":\"HEALTH_PLAN\"}", observedAt) + "]}", "contextVersionId");
        scopeId = created(ContextScopeApiIT.SCOPES, "{\"contextVersionId\":\"" + contextId
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[]}", "scopeVersionId");
    }

    /** Accepts a scan and returns its id; the response must be 202. */
    String accept() {
        ResponseEntity<String> response = send(HttpMethod.POST, "/v1/scans", token,
                "{\"contextVersionId\":\"" + contextId + "\",\"scopeVersionId\":\"" + scopeId + "\"}",
                "key-" + UUID.randomUUID());
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
        try {
            return ContextScopeApiIT.tree(response).path("scanId").asText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Accepts a scan with extra request headers (such as a traceparent) and returns its id; the response must be 202.
     * It uses a plain JDK client: the Boot test client is itself traced and would overwrite a traceparent header.
     */
    String accept(Map<String, String> extraHeaders) {
        java.net.http.HttpRequest.Builder request = java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create(http.getRootUri() + "/v1/scans"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", "key-" + UUID.randomUUID())
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                        "{\"contextVersionId\":\"" + contextId + "\",\"scopeVersionId\":\"" + scopeId + "\"}"));
        extraHeaders.forEach(request::header);
        try {
            java.net.http.HttpResponse<String> response = java.net.http.HttpClient.newHttpClient()
                    .send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
            return ContextScopeApiIT.JSON.readTree(response.body()).path("scanId").asText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * Accepts a second, distinct scan: a context with one fewer fact and a scope on it, so it is not the scan
     * {@link #accept()} already made (equal inputs are deduplicated to that scan).
     */
    String acceptAnother() {
        String observedAt = ContextScopeApiIT.observed();
        String otherContext = created(ContextScopeApiIT.CONTEXTS, "{\"assertions\":["
                + ContextScopeApiIT.assertion("hipaa.covered_entity", "{\"state\":\"KNOWN\",\"value\":true}", observedAt)
                + "]}", "contextVersionId");
        String otherScope = created(ContextScopeApiIT.SCOPES, "{\"contextVersionId\":\"" + otherContext
                + "\",\"regulations\":{\"include\":[\"hipaa\"]},\"items\":[]}", "scopeVersionId");
        ResponseEntity<String> response = send(HttpMethod.POST, "/v1/scans", token,
                "{\"contextVersionId\":\"" + otherContext + "\",\"scopeVersionId\":\"" + otherScope + "\"}",
                "key-" + UUID.randomUUID());
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(202);
        try {
            return ContextScopeApiIT.tree(response).path("scanId").asText();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String created(String path, String json, String member) {
        ResponseEntity<String> response = send(HttpMethod.POST, path, token, json, null);
        assertThat(response.getStatusCode().value()).as(response.getBody()).isEqualTo(201);
        try {
            return ContextScopeApiIT.id(response, member);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    ResponseEntity<String> send(HttpMethod method, String path, String bearer, String json, String key) {
        return send(http, method, path, bearer, json, key);
    }

    static ResponseEntity<String> send(TestRestTemplate http, HttpMethod method, String path, String bearer,
            String json, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(bearer);
        if (json != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return http.exchange(path, method, new HttpEntity<>(json, headers), String.class);
    }
}
