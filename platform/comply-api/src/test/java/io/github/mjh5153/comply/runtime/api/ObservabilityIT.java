package io.github.mjh5153.comply.runtime.api;

import static io.github.mjh5153.comply.runtime.api.ApiTestDatabase.DB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.mjh5153.comply.runtime.api.config.RuntimeConfiguration;
import io.github.mjh5153.comply.runtime.api.observability.RequestLoggingFilter;
import io.github.mjh5153.comply.runtime.api.security.TestTenantAuthenticator;
import io.github.mjh5153.comply.shared.domain.TenantId;
import io.micrometer.tracing.Tracer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.core.Ordered;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.yaml.snakeyaml.Yaml;

// @SpringBootTest switches tracing off by default; tracing is what is under test. No exporter is on the classpath
// and no OTLP endpoint is configured, so no span leaves the JVM.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@ExtendWith(OutputCaptureExtension.class)
class ObservabilityIT {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String PARENT_SPAN_ID = "00f067aa0ba902b7";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    Tracer tracer;

    @Autowired
    FilterRegistrationBean<RequestLoggingFilter> requestLogging;

    static TenantId activeTenant() {
        TenantId id = new TenantId(UUID.randomUUID());
        DB.seedTenant(id, "ACTIVE");
        return id;
    }

    static HttpHeaders headers(String token) {
        HttpHeaders headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }

    /** Parses every non-blank stdout line written since {@code from}; a non-JSON line fails the test. */
    static List<JsonNode> jsonLinesSince(CapturedOutput output, int from) throws Exception {
        List<JsonNode> lines = new ArrayList<>();
        for (String line : output.getOut().substring(from).split("\\R")) {
            if (!line.isBlank()) {
                lines.add(JSON.readTree(line));
            }
        }
        return lines;
    }

    /** Waits for a request log line; {@code route == null} matches any route. */
    static JsonNode awaitRequestLog(CapturedOutput output, int from, String method, String route, int status) {
        JsonNode[] found = new JsonNode[1];
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            for (JsonNode line : jsonLinesSince(output, from)) {
                if ("http_request_completed".equals(line.path("event").asText())
                        && method.equals(line.path("http_method").asText())
                        && (route == null || route.equals(line.path("http_route").asText()))
                        && status == line.path("http_status").asInt()) {
                    found[0] = line;
                    return true;
                }
            }
            return false;
        });
        return found[0];
    }

    /** Independent of TenantRefHasher: HMAC-SHA256 over the raw UUID text, first 16 bytes, hex. */
    static String expectedRef(TenantId tenant) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(ApiTestDatabase.TENANT_REF_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] digest = mac.doFinal(tenant.value().toString().getBytes(StandardCharsets.UTF_8));
        return "tr_" + HexFormat.of().formatHex(digest, 0, 16);
    }

    @Test
    @Tag("OBS-01")
    @Tag("TF-11")
    void OBS01_TF11_everyLogLineIsJsonOnStdoutAndTracingIsOpenTelemetry(CapturedOutput output) throws Exception {
        int from = output.getOut().length();
        int errFrom = output.getErr().length();
        TenantId tenant = activeTenant();

        http.exchange("/v1/me", HttpMethod.GET,
                new HttpEntity<>(headers(TestTenantAuthenticator.tokenFor(tenant, "s"))), String.class);
        http.exchange("/v1/me", HttpMethod.GET, new HttpEntity<>(headers(null)), String.class);
        awaitRequestLog(output, from, "GET", "/v1/me", 200);
        awaitRequestLog(output, from, "GET", "unmatched", 401);

        assertThat(jsonLinesSince(output, from)).isNotEmpty()
                .allSatisfy(line -> assertThat(line.has("@timestamp") && line.has("level")).isTrue());
        assertThat(output.getErr().substring(errFrom)).isBlank();
        assertThat(tracer.getClass().getName()).isEqualTo("io.micrometer.tracing.otel.bridge.OtelTracer");
    }

    /**
     * Enforces the purpose register on real output: every top-level key of every captured line must be in the
     * register's logAttributes (parsed from the YAML, no copy of the list), and no content or raw identifier
     * appears anywhere in the output.
     */
    @Test
    @Tag("DATA-21")
    @Tag("OBS-03")
    @SuppressWarnings("unchecked")
    void DATA21_OBS03_logsUseOnlyAllowListedKeysAndCarryNoContentOrRawIdentifiers(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();
        TenantId tenant = activeTenant();
        String token = TestTenantAuthenticator.tokenFor(tenant, "subject-marker-55d1");
        String rawTenant = tenant.value().toString();

        http.exchange("/v1/me?probe=QUERY-MARKER-7f3a", HttpMethod.GET, new HttpEntity<>(headers(token)), String.class);
        http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>("{\"note\":\"BODY-MARKER-91c2\"}", headers(token)), String.class);
        http.exchange("/v1/PATH-MARKER-3b9e/x?q=QUERY-MARKER-7f3a", HttpMethod.GET,
                new HttpEntity<>(headers(token)), String.class);
        http.exchange("/v1/me", HttpMethod.GET, new HttpEntity<>(headers("test:bad-token-marker-0c44")), String.class);
        HttpHeaders custom = headers(token);
        custom.set("X-Custom-Marker", "HEADER-MARKER-4e18");
        http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>("{\"tenantId\":\"" + UUID.randomUUID() + "\",\"n\":\"BODY-MARKER-91c2\"}", custom),
                String.class);
        awaitRequestLog(output, from, "GET", "/v1/me", 200);
        awaitRequestLog(output, from, "POST", null, 405);
        awaitRequestLog(output, from, "GET", "unmatched", 401);
        awaitRequestLog(output, from, "GET", "/**", 404); // the static-resource fallback template, never the raw path
        awaitRequestLog(output, from, "POST", "unmatched", 400);

        Map<String, Object> register = new Yaml().load(
                Files.readString(Path.of("..", "data-dictionary", "purpose-register.yaml")));
        Set<String> allowed = Set.copyOf((List<String>) register.get("logAttributes"));
        assertThat(allowed).as("allow-list parsed from the register").contains("@timestamp", "event", "tenant_ref");
        List<JsonNode> lines = jsonLinesSince(output, from);
        assertThat(lines.size()).isGreaterThanOrEqualTo(5);
        for (JsonNode line : lines) {
            Iterator<String> keys = line.fieldNames();
            while (keys.hasNext()) {
                assertThat(allowed).as("log attribute in %s", line).contains(keys.next());
            }
        }
        assertThat(output.getOut().substring(from)).doesNotContain(
                rawTenant, rawTenant.replace("-", ""), tenant.value().toString().toUpperCase(),
                token, "subject-marker-55d1", "bad-token-marker-0c44", "Bearer",
                "QUERY-MARKER-7f3a", "probe=", "BODY-MARKER-91c2", "HEADER-MARKER-4e18", "PATH-MARKER-3b9e",
                ApiTestDatabase.TENANT_REF_KEY);
    }

    @Test
    @Tag("OBS-01")
    @Tag("FR-12")
    void OBS01_FR12_requestLogsCarryRealTraceIdsAndAKeyedTenantRefOnlyWhenAuthenticated(CapturedOutput output)
            throws Exception {
        int from = output.getOut().length();
        TenantId tenant = activeTenant();
        HttpHeaders traced = headers(TestTenantAuthenticator.tokenFor(tenant, "s"));
        traced.set("traceparent", "00-" + TRACE_ID + "-" + PARENT_SPAN_ID + "-01");

        http.exchange("/v1/me", HttpMethod.GET, new HttpEntity<>(traced), String.class);
        JsonNode authenticated = awaitRequestLog(output, from, "GET", "/v1/me", 200);
        http.exchange("/v1/me", HttpMethod.GET,
                new HttpEntity<>(headers(TestTenantAuthenticator.tokenFor(tenant, "s"))), String.class);
        http.exchange("/v1/me", HttpMethod.GET, new HttpEntity<>(headers(null)), String.class);
        http.exchange("/v1/me", HttpMethod.POST,
                new HttpEntity<>("{\"tenantId\":\"x\"}", headers(TestTenantAuthenticator.tokenFor(tenant, "s"))),
                String.class);
        JsonNode unauthenticated = awaitRequestLog(output, from, "GET", "unmatched", 401);
        JsonNode guardRejected = awaitRequestLog(output, from, "POST", "unmatched", 400);
        List<JsonNode> okLines = new ArrayList<>();
        await().atMost(Duration.ofSeconds(5)).until(() -> {
            okLines.clear();
            for (JsonNode line : jsonLinesSince(output, from)) {
                if ("/v1/me".equals(line.path("http_route").asText()) && line.path("http_status").asInt() == 200) {
                    okLines.add(line);
                }
            }
            return okLines.size() == 2;
        });
        JsonNode untraced = okLines.get(1);

        // The trace id is the one propagated through the OpenTelemetry bridge; the span is a new server span.
        assertThat(authenticated.path("trace_id").asText()).isEqualTo(TRACE_ID);
        assertThat(authenticated.path("span_id").asText()).matches("[0-9a-f]{16}").isNotEqualTo("0".repeat(16))
                .isNotEqualTo(PARENT_SPAN_ID);
        assertThat(untraced.path("trace_id").asText()).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32))
                .isNotEqualTo(TRACE_ID);
        assertThat(untraced.path("span_id").asText()).matches("[0-9a-f]{16}").isNotEqualTo("0".repeat(16));
        // tenant_ref is the independently computed keyed hash of the raw UUID, present only when authenticated.
        assertThat(authenticated.path("tenant_ref").asText()).isEqualTo(expectedRef(tenant)).matches("tr_[0-9a-f]{32}");
        assertThat(untraced.path("tenant_ref").asText()).isEqualTo(expectedRef(tenant));
        assertThat(authenticated.path("duration_ms").isIntegralNumber()).isTrue();
        // Unauthenticated and body-guard-rejected requests still complete a line, with trace ids and no tenant_ref:
        // the logging filter wraps the guard and authentication and reads the attribute after the chain returns.
        for (JsonNode rejected : List.of(unauthenticated, guardRejected)) {
            assertThat(rejected.has("tenant_ref")).as("tenant_ref in %s", rejected).isFalse();
            assertThat(rejected.path("trace_id").asText()).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));
            assertThat(rejected.path("span_id").asText()).matches("[0-9a-f]{16}").isNotEqualTo("0".repeat(16));
        }
        assertThat(requestLogging.getOrder()).isEqualTo(RuntimeConfiguration.REQUEST_LOGGING_ORDER)
                .isGreaterThan(Ordered.HIGHEST_PRECEDENCE + 1)
                .isLessThan(RuntimeConfiguration.BODY_GUARD_ORDER)
                .isLessThan(RuntimeConfiguration.AUTHENTICATION_ORDER);
    }

    /**
     * Runs under a non-test profile ("local") so the key check is the only failure: under "prod" the SEC-01 guard
     * for TestTenantAuthenticator fires first on this test classpath. The key check is profile independent, so this
     * covers prod too, but a literal prod boot with a short key is not exercised here.
     */
    @Test
    @Tag("FR-12")
    void FR12_aMissingEmptyOrShortTenantRefKeyRefusesToStartAndTheKeyIsNeverEchoed(CapturedOutput output) {
        String marker = "short-key-marker-7d21";
        Map<String, Object> missing = new LinkedHashMap<>(ApiTestDatabase.properties());
        missing.remove("COMPLY_TENANT_REF_KEY");
        Map<String, Object> empty = new LinkedHashMap<>(ApiTestDatabase.properties());
        empty.put("COMPLY_TENANT_REF_KEY", "");
        Map<String, Object> shortKey = new LinkedHashMap<>(ApiTestDatabase.properties());
        shortKey.put("COMPLY_TENANT_REF_KEY", marker);

        assertThatThrownBy(() -> start(missing)).hasStackTraceContaining("COMPLY_TENANT_REF_KEY");
        assertThatThrownBy(() -> start(empty)).hasStackTraceContaining("at least 32 bytes");
        assertThatThrownBy(() -> start(shortKey)).hasStackTraceContaining("at least 32 bytes")
                .satisfies(e -> assertThat(e.toString()).doesNotContain(marker));
        assertThat(output.getAll()).doesNotContain(marker);
    }

    private static void start(Map<String, Object> properties) {
        new SpringApplicationBuilder(ComplyApiApplication.class)
                .profiles("local")
                .properties("server.port=0")
                .properties(properties)
                .run().close();
    }
}
