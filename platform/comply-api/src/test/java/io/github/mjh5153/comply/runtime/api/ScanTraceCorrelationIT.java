package io.github.mjh5153.comply.runtime.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mjh5153.comply.Implements;
import io.github.mjh5153.comply.adapters.jdbc.testing.ScanSeeds;
import io.github.mjh5153.comply.observability.Traceparents;
import io.github.mjh5153.comply.runtime.api.testing.LogCapture;
import io.github.mjh5153.comply.runtime.api.testing.RecordingCommandPublisher;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A scan accepted with an incoming traceparent carries that trace into its log event, its outbox row and its
 * publish (GCP-12). Sampling is forced on here only; production keeps Spring Boot's default.
 */
// @SpringBootTest switches tracing off by default; tracing is what is under test.
@AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.tracing.sampling.probability=1.0")
@ActiveProfiles("test")
@Import(RecordingCommandPublisher.Config.class)
@Implements({"GCP-12"})
class ScanTraceCorrelationIT {
    static final String TRACE = "4bf92f3577b34da6a3ce929d0e0e4736";
    static final String INCOMING = "00-" + TRACE + "-00f067aa0ba902b7-01";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ApiTestDatabase.register(registry);
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    RecordingCommandPublisher publisher;

    JdbcClient admin = ApiTestDatabase.DB.admin();

    @BeforeEach
    void seed() {
        ScanSeeds.retireActiveScans(admin);
        publisher.reset();
        ScanSeeds.publishedRuleset(ApiTestDatabase.DB,
                List.of(ContextScopeApiIT.predicate("{\"op\":\"fact.equals\",\"fact\":\"hipaa.covered_entity\",\"value\":true}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.in\",\"fact\":\"hipaa.entity_type\",\"values\":[\"HEALTH_PLAN\"]}"),
                        ContextScopeApiIT.predicate("{\"op\":\"fact.atLeast\",\"fact\":\"hipaa.workforce_size\",\"min\":50}")),
                List.of("nist:ac-1", "nist:ac-2", "nist:ac-3"));
    }

    @AfterAll
    static void leaveNothingActive() {
        ScanSeeds.retireActiveScans(ApiTestDatabase.DB.admin());
    }

    private UUID acceptScanWithHeader(String name, String value) {
        return UUID.fromString(new ScanIntake(http).accept(Map.of(name, value)));
    }

    private String storedTraceparent(UUID scanId) {
        return admin.sql("select o.traceparent from comply.outbox_event o where o.payload->>'scanId' = :scan")
                .param("scan", scanId.toString()).query(String.class).single();
    }

    @Test
    @Tag("GCP-12")
    void GCP12_anAcceptedScanCarriesTheCallersTraceIntoItsLogEventOutboxRowAndPublish() {
        LogCapture logs = LogCapture.start();
        try {
            UUID scanId = acceptScanWithHeader("traceparent", INCOMING);

            List<Map<String, Object>> accepted = logs.events("scan_accepted");
            assertThat(accepted).extracting(e -> e.get("scan_id")).contains(scanId.toString());
            Map<String, Object> event = accepted.stream()
                    .filter(e -> scanId.toString().equals(e.get("scan_id"))).findFirst().orElseThrow();
            assertThat(event.get("trace_id")).isEqualTo(TRACE);

            assertThat(Traceparents.traceId(storedTraceparent(scanId))).isEqualTo(TRACE);

            assertThat(publisher.published()).anySatisfy(p -> {
                assertThat(p.messageJson()).contains(scanId.toString());
                assertThat(Traceparents.traceId(p.attributes().get("traceparent"))).isEqualTo(TRACE);
            });
        } finally {
            logs.stop();
        }
    }

    @Test
    @Tag("GCP-12")
    void GCP12_aScanAcceptedWithoutAnIncomingTraceStillGetsAValidTraceparent() {
        UUID scanId = acceptScanWithHeader("x-no-trace", "1");
        assertThat(Traceparents.valid(storedTraceparent(scanId))).isTrue();
    }
}
